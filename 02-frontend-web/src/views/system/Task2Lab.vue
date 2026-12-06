<script setup lang="ts">
import { ref, onMounted } from 'vue'
import MainLayout from '@/components/MainLayout.vue'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const evidence = ref<any>({})
const products = ref<any[]>([])
const productId = ref('')
const busy = ref(false), error = ref(''), note = ref('')
const requests = ref<{ number: number; instance: string; upstream: string; milliseconds: number }[]>([])
const cacheRows = ref<{ number: number; instance: string; result: string; name: string; milliseconds: number }[]>([])
const command = 'powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\\08-environment\\Verify-Task2-Lab.ps1'
const strategyNames: Record<string, string> = { round_robin: '轮询', least_conn: '最少连接', ip_hash: 'IP 哈希' }

async function api(path: string, method = 'GET') {
  const start = performance.now()
  const response = await fetch('/api' + path, {
    method, cache: 'no-store', headers: { Authorization: `Bearer ${auth.currentUser?.token || ''}` },
  })
  const text = await response.text()
  const data = text ? JSON.parse(text) : null
  if (!response.ok || (data?.code && data.code !== 200)) {
    throw new Error(data?.msg || `请求失败：HTTP ${response.status}；请使用任务二入口及管理员账号。`)
  }
  return { data: data?.code ? data.data : data, headers: response.headers, milliseconds: Math.round(performance.now() - start) }
}
async function run(action: () => Promise<void>) {
  busy.value = true; error.value = ''; note.value = ''
  try { await action() } catch (e: any) { error.value = e.message || '请求失败' } finally { busy.value = false }
}
async function refresh() {
  await run(async () => {
    evidence.value = (await api('/task2/evidence')).data
    products.value = (await api('/products')).data || []
    if (!productId.value && products.value.length) productId.value = String(products.value[0].id)
  })
}
async function routeRequests() {
  requests.value = []
  await run(async () => {
    for (let i = 1; i <= 12; i++) {
      const result = await api('/task2/instance')
      requests.value.push({ number: i, instance: result.data.instance, upstream: result.headers.get('X-MouseMES-Upstream') || '', milliseconds: result.milliseconds })
    }
    note.value = `已发送 ${requests.value.length} 次真实请求，命中 ${new Set(requests.value.map(r => r.instance)).size} 个节点。当前策略：${strategyNames[evidence.value.state?.strategy] || '未知'}。`
  })
}
async function testCache() {
  cacheRows.value = []
  await run(async () => {
    if (!productId.value) throw new Error('请先选择一个现有产品。')
    await api(`/task2/cache/${productId.value}/evict`, 'POST')
    for (let i = 1; i <= 2; i++) {
      const result = await api(`/products/${productId.value}`)
      cacheRows.value.push({ number: i, instance: result.headers.get('X-MouseMES-Instance') || '', result: result.headers.get('X-MouseMES-Cache') || '', name: result.data?.productName || '产品不存在', milliseconds: result.milliseconds })
    }
    note.value = '已清理所选产品的缓存并查询两次；此次操作不修改产品资料。MISS 表示查库，HIT 表示命中 Redis。'
  })
}
async function copyCommand() {
  try { await navigator.clipboard.writeText(command); note.value = '已复制。请在项目根目录的 PowerShell 中执行，结束后点“刷新结果”。' }
  catch { note.value = '请手动复制下方命令，在项目根目录执行。' }
}
function checkName(name: string) {
  if (name.startsWith('IP hash is stable for simulated client ')) return '模拟来源 IP 哈希稳定：' + name.split(' ').pop()
  const labels: Record<string, string> = {
    'Round robin reaches both real Java instances': '轮询请求到达两个真实 Java 实例',
    'Two users share Redis login state across nodes': '两用户并发访问，共享 Redis 登录会话',
    'Least connections avoids the node with an active request': '最少连接避开正在处理延时请求的节点',
    'IP hash distributes simulated clients': '不同模拟来源 IP 分配到两个节点',
    'Normal listener ignores the simulated-client header': '正常入口忽略模拟 IP 请求头',
    'First product request reads MySQL; the other node hits shared Redis': '第一次请求查 MySQL，另一节点命中 Redis',
    'Product cache has a bounded TTL': '产品缓存有效期为 300 秒以内',
    'Product mutation invalidates both nodes after commit': '产品修改提交后，两节点缓存失效',
    'Product-and-process configuration updates invalidate the same business cache': '产品与工艺页面修改后，缓存同步失效',
    'Deleting a cached product cannot return its stale value': '删除产品后不返回旧缓存',
    'Verification page reads real deployment evidence': '验收页读取真实部署信息',
    'Non-administrators cannot access the verification console': '非管理员无法访问验收控制台',
    'Photo enrollment reaches inference and rejects a blank image normally': '照片录入已连通推理服务，正常拒绝空白图片',
    'Interactive cache verification evicts cache without modifying product data': '页面验证可清理缓存，产品数据保持原值',
  }
  return labels[name] || name
}
onMounted(refresh)
</script>

<template>
  <MainLayout hide-agent>
    <div class="task2-lab">
      <div class="heading"><div><p class="eyebrow">NGINX + REDIS · 系统运行监控</p><h1>负载均衡与缓存监控</h1><p>从统一入口发送真实请求，查看响应节点、缓存来源与自动验收证据。</p></div><button :disabled="busy" @click="refresh">刷新结果</button></div>
      <p v-if="error" role="alert" class="message error">{{ error }}</p>
      <p v-if="note" role="status" class="message">{{ note }}</p>
      <div class="metrics">
        <article><span>当前负载均衡策略</span><strong>{{ strategyNames[evidence.state?.strategy] || '待读取' }}</strong><small>统一入口 127.0.0.1:8090</small></article>
        <article><span>后端实例</span><strong>node-a / node-b</strong><small>8087 / 8088 · 共享 MySQL 与 Redis</small></article>
        <article><span>最近一次自动验收</span><strong>{{ evidence.verification?.success ? `${evidence.verification.checks.length} 项通过` : '等待验收' }}</strong><small>{{ evidence.verification?.finishedAt || '执行下方验收命令生成结果' }}</small></article>
      </div>
      <section>
        <div class="section-heading"><div><h2>1. 查看请求分流</h2><p>轮询策略下应看到两个节点；IP 哈希下本机同一来源保持在一个节点。</p></div><button class="primary" :disabled="busy" @click="routeRequests">{{ busy ? '处理中…' : '发送 12 次请求' }}</button></div>
        <div class="nodes"><div v-for="node in ['node-a', 'node-b']" :key="node"><strong>{{ node }}</strong><span>{{ requests.filter(r => r.instance === node).length }} 次请求</span></div></div>
        <div v-if="requests.length" class="request-grid"><div v-for="row in requests" :key="row.number" :class="row.instance"><span>#{{ row.number }} · {{ row.instance }}</span><small>{{ row.upstream }} · {{ row.milliseconds }} ms</small></div></div>
      </section>
      <section>
        <div class="section-heading"><div><h2>2. 验证 Redis 业务缓存</h2><p>清理所选产品的缓存，再连续查询两次；产品数据保持原值。</p></div><button class="primary" :disabled="busy || !productId" @click="testCache">验证首次查库与缓存命中</button></div>
        <label>选择产品 <select v-model="productId" :disabled="busy"><option v-for="product in products" :key="product.id" :value="String(product.id)">{{ product.productCode }} · {{ product.productName }}</option></select></label>
        <div v-if="cacheRows.length" class="table-wrap"><table><thead><tr><th>请求</th><th>实际节点</th><th>数据来源</th><th>产品</th><th>耗时</th></tr></thead><tbody><tr v-for="row in cacheRows" :key="row.number"><td>第 {{ row.number }} 次</td><td>{{ row.instance }}</td><td><b :class="row.result === 'HIT' ? 'hit' : 'miss'">{{ row.result === 'HIT' ? 'Redis · HIT' : row.result === 'MISS' ? 'MySQL · MISS' : row.result }}</b></td><td>{{ row.name }}</td><td>{{ row.milliseconds }} ms</td></tr></tbody></table></div>
        <p class="hint">缓存 TTL 为 300 秒。耗时包含网络和应用处理，用于观察请求，不代表性能基准测试。</p>
      </section>
      <section>
        <div class="section-heading"><div><h2>3. 完整自动验收记录</h2><p>包含最少连接、模拟 IP 哈希，以及修改、删除后的缓存失效；页面展示脚本实际生成的结果。</p></div><button @click="copyCommand">复制验收命令</button></div>
        <pre>{{ command }}</pre>
        <p class="hint">在项目根目录执行，完成后刷新本页。脚本使用临时账号和产品，结束时清理；记录不会由本页伪造或自动标记通过。</p>
        <p v-if="evidence.verification" class="result-status">清理错误：{{ evidence.verification.cleanupErrors?.length || 0 }} · IP 哈希：12 个模拟来源 IP，尚未进行多台电脑实测。</p>
        <ul class="checks"><li v-for="(check, index) in evidence.verification?.checks || []" :key="index">
          <span class="hit">✓ 已通过</span> {{ checkName(check.name) }}
          <div v-if="check.accounts" class="table-wrap">
            <p class="hint">以下为脚本生成的临时测试账号，结束时清理。监控页只向管理员开放；操作工通过业务接口参与并发访问和跨节点会话验证。</p>
            <table><thead><tr><th>临时工号</th><th>角色</th><th>并发阶段请求</th><th>跨节点复查</th><th>node-a 总次数</th><th>node-b 总次数</th></tr></thead>
              <tbody><tr v-for="account in check.accounts" :key="account.userCode"><td>{{ account.userCode }}</td><td>{{ account.role }}</td><td>{{ account.concurrentRequestCount }}</td><td>{{ account.crossNodeCheckCount }}</td><td>{{ account.nodeRequests['node-a'] || 0 }}</td><td>{{ account.nodeRequests['node-b'] || 0 }}</td></tr></tbody>
            </table>
          </div>
          <details><summary>查看原始证据</summary><pre>{{ JSON.stringify(check, null, 2) }}</pre></details>
        </li></ul>
        <details><summary>切换三种负载均衡策略</summary><p>在项目根目录执行以下任一命令，再刷新本页查看策略。</p><pre v-for="strategy in ['round_robin', 'least_conn', 'ip_hash']" :key="strategy">powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\08-environment\Set-Task2-Balancing.ps1 -Strategy {{ strategy }}</pre></details>
      </section>
    </div>
  </MainLayout>
</template>

<style scoped>
.task2-lab{color:#544839;max-width:1400px;margin:auto}.heading,.section-heading{display:flex;justify-content:space-between;align-items:center;gap:20px}.heading{margin:12px 0 28px}.eyebrow{letter-spacing:2px;font-size:12px;color:#986e43;font-weight:700}h1{font-size:30px;font-weight:700;margin:8px 0}h2{font-size:21px;font-weight:700;margin:0 0 8px}p{line-height:1.7;margin:6px 0;color:#887b6b}button{border:1px solid #d6cbbb;border-radius:10px;padding:11px 18px;background:white;white-space:nowrap;font-weight:600}button.primary{background:#88603c;color:white;border-color:#88603c}button:disabled{opacity:.5;cursor:wait}.metrics{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:16px;margin-bottom:24px}.metrics article,section{background:#fff;border:1px solid #e3dacc;border-radius:16px;padding:24px}.metrics span,.metrics strong,.metrics small{display:block}.metrics span{color:#918270}.metrics strong{font-size:23px;margin:12px 0}.metrics small{color:#978a7a;overflow-wrap:anywhere}section{margin-bottom:20px}.section-heading{margin-bottom:20px}.nodes{display:flex;gap:16px;margin-bottom:14px}.nodes>div{flex:1;display:flex;justify-content:space-between;background:#f7f3ec;padding:18px;border-radius:10px}.request-grid{display:grid;grid-template-columns:repeat(4,1fr);gap:8px}.request-grid>div{border-left:3px solid #987244;background:#fbf6ee;padding:12px;border-radius:6px}.request-grid>div.node-b{border-color:#658979;background:#eff6f1}.request-grid small{display:block;color:#8a8174;margin-top:5px}select{padding:10px;border:1px solid #dacfbf;border-radius:8px;min-width:250px;margin-left:10px;max-width:100%}table{border-collapse:collapse;width:100%;margin-top:18px;text-align:left}th,td{padding:13px;border-bottom:1px solid #ece6dc}th{background:#f7f4ee;color:#867966}.hit{color:#44735b}.miss{color:#a16b25}.hint{font-size:13px;margin-top:14px}.message{padding:14px 18px;background:#edf5ef;border-radius:10px;margin-bottom:20px}.error{background:#f9eae7;color:#b24436}.checks{list-style:none;padding:0;margin-top:20px}.checks li{padding:12px 0;border-bottom:1px solid #eee7dd}.checks li>span{margin-right:12px;font-weight:600}details{margin-top:10px;font-size:14px}summary{cursor:pointer;color:#88603c}pre{background:#f6f3ed;border-radius:8px;padding:15px;overflow:auto;font-size:13px;margin:14px 0}.result-status{font-size:14px}.table-wrap{overflow:auto}@media(max-width:950px){.metrics{grid-template-columns:1fr}.heading,.section-heading{align-items:flex-start;flex-direction:column}.request-grid{grid-template-columns:repeat(2,1fr)}}
</style>
