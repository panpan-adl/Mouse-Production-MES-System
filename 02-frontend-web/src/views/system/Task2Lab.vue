<script setup lang="ts">
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import MainLayout from '@/components/MainLayout.vue'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const live = ref<any>({})
const presentation = ref(false), autoRefresh = ref(true), selectedStrategy = ref('round_robin')
let timer: ReturnType<typeof setInterval> | undefined
let liveLoading = false
const recent = computed<any[]>(() => live.value.events || [])
const report = computed(() => evidence.value.verification)
const historical = (prefix: string) => report.value?.checks?.find((c: any) => c.name.startsWith(prefix))
const counts = computed(() => ['node-a','node-b'].map(node => ({node, count: recent.value.filter(r => r.instance === node).length})))
const total = computed(() => counts.value.reduce((sum, r) => sum+r.count, 0))
const sources = computed(() => {
  const grouped = new Map<string, any>()
  for (const event of recent.value) {
    const key = event.client + ':' + event.listener
    if (!grouped.has(key)) grouped.set(key, {client:event.client, listener:event.listener, nodes:new Set<string>(), count:0})
    const row = grouped.get(key); row.count++; if(event.instance) row.nodes.add(event.instance)
  }
  const rank = (row: any) => row.listener === '8090' ? (row.client === '127.0.0.1' ? 1 : 0) : row.listener === '8093' ? 3 : 2
  return Array.from(grouped.values()).sort((a,b) => rank(a)-rank(b))
})
const cacheEvents = computed(() => recent.value.filter(e => e.path === '/api/products/'+productId.value && e.cache))
const productCache = computed(() => live.value.cache?.productId === Number(productId.value) ? live.value.cache : null)
function time(value: string) { return value ? new Date(value).toLocaleString('zh-CN',{hour12:false}) : '暂无记录' }
async function loadLive() {
  if(liveLoading) return
  liveLoading=true
  try {
    live.value=(await api('/task2/live'+(productId.value?'?productId='+productId.value:''))).data
    if(evidence.value.state && live.value.strategy) evidence.value.state.strategy=live.value.strategy
  }
  catch(e:any){ error.value=e.message || '实时状态读取失败' }
  finally { liveLoading=false }
}
function escapePresentation(e: KeyboardEvent) { if(e.key==='Escape') presentation.value=false }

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
    if (!productId.value && products.value.length) productId.value = String(products.value.find(p => p.productCode?.includes('CTRL'))?.id || products.value[0].id)
    await loadLive()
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
    await loadLive()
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
    'Overview probes both real backend nodes': '总览实时探测两个真实后端实例',
    'Overview exposes bounded access evidence without credentials': '总览只展示有限日志，排除凭证与查询参数',
  }
  return labels[name] || name
}
onMounted(() => {
  refresh()
  timer=setInterval(() => { if(autoRefresh.value && !busy.value) loadLive() },5000)
  window.addEventListener('keydown', escapePresentation)
})
onBeforeUnmount(() => { if(timer) clearInterval(timer); window.removeEventListener('keydown', escapePresentation) })
</script>

<template>
  <MainLayout hide-agent full-width>
    <div class="overview" :class="{ presentation }">
      <header class="board-header">
        <div><div class="eyebrow">任务二演示总览 <span>NGINX / REDIS</span></div><h1>负载均衡与缓存监控</h1><p>在 PowerShell 执行验证，在这里集中查看真实请求与运行证据。</p></div>
        <div class="toolbar"><label><input v-model="autoRefresh" type="checkbox"> 每 5 秒刷新</label><button :disabled="busy" @click="refresh">刷新数据</button><button class="primary" @click="presentation=!presentation">{{ presentation?'退出投屏 · Esc':'投屏模式' }}</button></div>
      </header>
      <div v-if="error" class="alert" role="alert">{{ error }}</div><div v-if="note" class="notice" role="status">{{ note }}</div>
      <div class="summary-grid">
        <article><span class="label">当前部署策略</span><strong>{{ strategyNames[evidence.state?.strategy] || '待读取' }}</strong><small>统一入口 {{ evidence.state?.url || '待读取' }}</small></article>
        <article v-for="node in live.nodes || [{instance:'node-a',port:8087},{instance:'node-b',port:8088}]" :key="node.instance"><span class="label">后端实例 · {{ node.port }}</span><strong><i :class="node.reachable===undefined?'pending':node.reachable?'online':'offline'"></i>{{ node.instance }}</strong><small>{{ node.reachable===undefined?'等待健康探测':node.reachable?'在线 · 实际接口探测通过':'当前不可达或身份检查失败' }}</small></article>
        <article><span class="label">历史自动验证 · 非实时状态</span><strong>{{ report ? report.success ? `${report.checks.length} 项通过` : '上次未通过' : '暂无记录' }}</strong><small>{{ time(report?.finishedAt) }}</small></article>
      </div>
      <div class="observation"><span class="live-dot"></span>实时观察窗口：最近 {{ recent.length }} 条业务请求，最多 100 条 <span>采集于 {{ time(live.observedAt) }}</span><span>节点探测请求不计入分流统计</span></div>
      <div class="main-grid">
        <section class="panel routing">
          <div class="panel-heading"><div><span class="step">01 / NGINX</span><h2>三种策略与请求分流</h2></div><button :disabled="busy" @click="routeRequests">发送 12 次请求</button></div>
          <div class="tabs"><button v-for="(label,key) in strategyNames" :key="key" :class="{active:selectedStrategy===key}" @click="selectedStrategy=String(key)">{{ label }}<span v-if="evidence.state?.strategy===key"> · 当前</span></button></div>
          <div class="node-bars"><div v-for="row in counts" :key="row.node"><div><b>{{ row.node }}</b><span>{{ row.count }} 次</span></div><div class="track"><div :class="row.node" :style="{width:(total?row.count/total*100:0)+'%'}"></div></div></div></div>
          <div class="strategy-detail" v-if="selectedStrategy==='round_robin'"><h3>轮询：观察两个节点都收到请求</h3><p>上方为最近业务日志的分配次数，包含浏览器和 PowerShell 流量，不要求严格各占一半。</p><div v-if="requests.length" class="request-dots"><span v-for="r in requests" :key="r.number" :class="r.instance">{{ r.number }} · {{ r.instance }}</span></div></div>
          <div class="strategy-detail" v-else-if="selectedStrategy==='least_conn'"><h3>最少连接：让空闲节点接手新请求</h3><p>在 PowerShell 运行慢请求与并发请求脚本，时间重叠才构成证据。下方对照来自历史自动验证，不代表刚发生的请求。</p><div v-if="historical('Least connections')" class="comparison"><div><small>历史慢请求节点</small><b>{{ historical('Least connections').heldNode }}</b></div><div><small>历史快速请求</small><b>{{ historical('Least connections').quickRequests?.join(' / ') }}</b></div></div><p v-else>尚无历史最少连接记录。</p></div>
          <div class="strategy-detail" v-else><h3>IP 哈希：同一来源稳定分配</h3><p>观察右侧真实来源记录。同一 IP 应保持稳定；不同 IP 可以落到同一节点。切换策略前后的混合日志不能单独证明稳定性。</p><small>历史模拟来源：{{ Object.keys(historical('IP hash distributes')?.assignments || {}).length }} 个；不作为真实多机证据。</small></div>
          <details><summary>查看所选策略的切换命令</summary><p>上方选项卡只切换说明；实际策略请在项目根目录执行命令，再点击“刷新数据”。</p><pre>powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\08-environment\Set-Task2-Balancing.ps1 -Strategy {{ selectedStrategy }}</pre></details>
        </section>
        <section class="panel cache">
          <div class="panel-heading"><div><span class="step">02 / REDIS</span><h2>产品缓存生命周期</h2></div><span class="badge">产品详情接口</span></div>
          <select v-model="productId" :disabled="busy" aria-label="选择缓存观察产品" @change="cacheRows=[]; loadLive()"><option v-for="p in products" :key="p.id" :value="String(p.id)">{{ p.productCode }} · {{ p.productName }}</option></select>
          <div class="lifecycle"><div><b>MISS</b><small>MySQL 查库</small></div><span>→</span><div><b>写入 Redis</b><small>有效期 300 秒</small></div><span>→</span><div><b>HIT</b><small>跨节点共享</small></div></div>
          <div class="cache-state"><span>所选产品当前缓存</span><b>{{ !productCache?'待读取':!productCache.available?'Redis 不可用':productCache.ttl===-2?'不存在':productCache.ttl===-1?'存在 · 未设置过期':`存在 · 剩余 ${productCache.ttl} 秒` }}</b></div>
          <button class="primary" :disabled="busy || !productId" @click="testCache().then(loadLive)">验证首次查库 → 再次命中</button><p class="hint">此按钮主动清理缓存后查询两次，不修改产品。修改失效演示请在 PowerShell 中操作，不要用此按钮代替。</p>
          <div class="result-pair" v-if="cacheRows.length"><article v-for="r in cacheRows" :key="r.number"><small>本次第 {{ r.number }} 次请求 · {{ r.instance }}</small><strong :class="r.result==='HIT'?'green':'amber'">{{ r.result || '未返回标记' }}</strong><span>{{ r.milliseconds }} ms</span></article></div>
          <div class="table-wrap"><table><thead><tr><th>最近所选产品查询</th><th>节点</th><th>缓存</th></tr></thead><tbody><tr v-for="(e,i) in cacheEvents.slice(-4).reverse()" :key="i"><td>{{ time(e.time) }}</td><td>{{ e.instance }}</td><td :class="e.cache==='HIT'?'green':'amber'">{{ e.cache }}</td></tr><tr v-if="!cacheEvents.length"><td colspan="3" class="empty">观察窗口内暂无该产品的缓存查询记录</td></tr></tbody></table></div>
          <details><summary>历史修改失效证据</summary><p>{{ historical('Product mutation invalidates')?'上次自动脚本已验证修改后失效。':'暂无修改后失效记录。' }} 时间：{{ time(report?.finishedAt) }}</p><p>现场演示：先确认缓存存在 → 修改测试产品 → EXISTS 为 0 → 查询新值 MISS → 再查 HIT → 恢复原资料。</p></details>
        </section>
        <section class="panel sources">
          <div class="panel-heading"><div><span class="step">03 / CLIENTS</span><h2>来源 IP 与多用户证据</h2></div><span class="badge">真实日志</span></div>
          <div class="table-wrap"><table><thead><tr><th>来源 IP</th><th>类型</th><th>节点</th><th>次数</th></tr></thead><tbody><tr v-for="row in sources" :key="row.client+row.listener"><td>{{ row.client }}</td><td>{{ row.listener==='8093'?'模拟入口':row.listener==='8090'?(row.client==='127.0.0.1'?'本机':'网络来源'):'旧日志 · 未标记入口' }}</td><td>{{ Array.from(row.nodes).join(' / ') }}</td><td>{{ row.count }}</td></tr><tr v-if="!sources.length"><td colspan="4" class="empty">等待业务请求；无记录不代表验证通过</td></tr></tbody></table></div>
          <p class="hint">当前日志不记录员工身份。已有员工账号请结合浏览器身份与响应头截图；网络来源还需和队友电脑 IP 对照，不能仅凭 IP 数量判断多机通过。</p>
          <details><summary>查看历史两账号验证</summary><p>以下是上次脚本创建并清理的临时账号，不是当前在线员工。{{ time(report?.finishedAt) }}</p><div v-for="account in historical('Two users')?.accounts || []" :key="account.userCode" class="account"><b>{{ account.role }} · {{ account.userCode }}</b><span>node-a {{ account.nodeRequests['node-a'] || 0 }} 次 / node-b {{ account.nodeRequests['node-b'] || 0 }} 次</span></div></details>
        </section>
        <section class="panel traffic">
          <div class="panel-heading"><div><span class="step">04 / EVIDENCE</span><h2>最近业务请求</h2></div><span class="badge">只读 · 最多显示 8 条</span></div>
          <div class="table-wrap"><table><thead><tr><th>时间</th><th>业务路径</th><th>节点</th><th>状态</th><th>上游耗时</th></tr></thead><tbody><tr v-for="(e,i) in recent.slice(-8).reverse()" :key="i"><td>{{ e.time?.slice(11,19) }}</td><td class="path" :title="e.path">{{ e.path }}</td><td>{{ e.instance || '—' }}</td><td :class="e.status==='200'?'green':'amber'">{{ e.status }}</td><td>{{ e.upstream_time || '—' }} s</td></tr><tr v-if="!recent.length"><td colspan="5" class="empty">暂无访问记录</td></tr></tbody></table></div>
          <p class="hint">读取 Nginx 日志，不包含请求令牌和请求正文。耗时仅供观察，不作为性能基准。</p>
        </section>
      </div>
      <footer class="history"><details><summary>历史自动验证明细 · {{ report?.checks?.length || 0 }} 项记录 · {{ time(report?.finishedAt) }}</summary><div class="history-tools"><p>历史结果不会随页面刷新变为本次通过。需在项目根目录运行脚本，再刷新读取。</p><button @click="copyCommand">复制自动验证命令</button></div><pre>{{ command }}</pre><div class="check-grid"><details v-for="(check,i) in report?.checks || []" :key="i"><summary><span class="green">✓</span> {{ checkName(check.name) }}</summary><pre>{{ JSON.stringify(check,null,2) }}</pre></details></div><p>清理错误：{{ report?.cleanupErrors?.length || 0 }}。自动 IP 测试为模拟来源，真实多机证据需单独保存。</p></details></footer>
    </div>
  </MainLayout>
</template>

<style scoped>
.overview{--ink:#483b2d;--muted:#877c6d;--line:#e7dfd2;color:var(--ink);max-width:1660px;margin:auto}.overview.presentation{position:fixed;inset:0;z-index:3000;overflow:auto;max-width:none;background:#f7f5ef;padding:24px 32px}.board-header{display:flex;justify-content:space-between;align-items:center;gap:20px;margin:0 0 20px}.eyebrow{font-size:12px;font-weight:700;letter-spacing:2px;color:#986f43}.eyebrow span{margin-left:16px;color:#9a9287;letter-spacing:1px}h1{font-size:30px;font-weight:750;margin:5px 0}p{font-size:13px;color:var(--muted);line-height:1.65;margin:6px 0}.toolbar{display:flex;align-items:center;gap:10px;flex-wrap:wrap}.toolbar label{font-size:12px;display:flex;align-items:center;gap:6px}button{border:1px solid #d8cbb9;background:#fff;padding:10px 15px;border-radius:9px;font-weight:600;font-size:13px;cursor:pointer}button:disabled{opacity:.5;cursor:wait}button.primary{background:#88613e;border-color:#88613e;color:white}.summary-grid{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:12px}.summary-grid article{background:#fff;border:1px solid var(--line);border-radius:12px;padding:17px 20px}.label{color:var(--muted);font-size:12px}.summary-grid strong{display:flex;align-items:center;gap:9px;font-size:25px;margin:9px 0 5px}.summary-grid small{display:block;color:var(--muted);font-size:11px;overflow-wrap:anywhere}i,.live-dot{display:inline-block;width:8px;height:8px;border-radius:100%;background:#aaa}.online,.live-dot{background:#5b8a70}.offline{background:#bd6554}.pending{background:#bea570}.observation{display:flex;align-items:center;gap:10px;font-size:11px;color:var(--muted);margin:14px 0;flex-wrap:wrap}.observation>span:not(.live-dot){margin-left:auto}.main-grid{display:grid;grid-template-columns:1fr 1fr;gap:14px}.panel{border:1px solid var(--line);border-radius:13px;background:#fff;padding:20px;min-width:0}.panel-heading{display:flex;align-items:center;justify-content:space-between;gap:12px;margin-bottom:16px}.step{font-size:10px;letter-spacing:1.7px;font-weight:700;color:#a17a4c}h2{font-size:19px;font-weight:700;margin-top:3px}h3{font-size:14px;font-weight:650}.badge{font-size:10px;color:#8c7e6c;background:#f5f1e9;border:1px solid var(--line);padding:5px 8px;border-radius:6px;white-space:nowrap}.tabs{display:flex;gap:6px;background:#f6f3ed;border-radius:9px;padding:4px}.tabs button{flex:1;border-color:transparent;padding:8px 3px;background:transparent;color:var(--muted);font-size:12px}.tabs button.active{background:#fff;border-color:#dfd4c3;color:#775332;box-shadow:0 1px 3px #00000008}.node-bars{margin:18px 0}.node-bars>div{margin-top:11px}.node-bars>div>div:first-child{display:flex;justify-content:space-between;font-size:12px;margin-bottom:6px}.track{height:9px;background:#f0ede7;border-radius:5px;overflow:hidden}.track>div{height:100%;border-radius:5px;transition:width .3s}.node-a{background:#af8350}.node-b{background:#729487}.strategy-detail{min-height:90px;background:#faf8f3;border-radius:9px;padding:12px}.request-dots{display:flex;flex-wrap:wrap;gap:5px;margin-top:9px}.request-dots span{padding:4px 6px;color:white;font-size:10px;border-radius:4px}.comparison{display:flex;gap:10px;margin-top:10px}.comparison>div{background:white;padding:8px;border:1px solid var(--line);border-radius:6px;min-width:0}.comparison small,.comparison b{display:block}.comparison b{font-size:12px;overflow-wrap:anywhere}.comparison small{font-size:10px;color:var(--muted)}select{width:100%;border:1px solid #d9cebe;border-radius:8px;padding:9px;font-size:12px;background:white}.lifecycle{display:flex;align-items:center;justify-content:space-between;gap:7px;margin:16px 0}.lifecycle>div{text-align:center;background:#f6f3ec;flex:1;padding:12px 3px;border-radius:8px}.lifecycle b{font-size:13px;display:block}.lifecycle small{font-size:10px;color:var(--muted)}.lifecycle>span{color:#ad9678}.cache-state{display:flex;justify-content:space-between;gap:10px;font-size:12px;margin-bottom:12px}.cache-state>span{color:var(--muted)}.hint{font-size:11px}.green{color:#44785b}.amber{color:#a36d2c}.result-pair{display:flex;gap:10px;margin-top:12px}.result-pair article{flex:1;background:#f8f6f0;border-radius:8px;padding:10px}.result-pair small,.result-pair span{display:block;font-size:10px;color:var(--muted)}.result-pair strong{font-size:24px}.table-wrap{overflow:auto}table{border-collapse:collapse;width:100%;font-size:11px;text-align:left}th{font-weight:500;color:var(--muted);background:#f8f6f1}td,th{padding:9px 7px;border-bottom:1px solid #eee9df;white-space:nowrap}.path{max-width:200px;overflow:hidden;text-overflow:ellipsis}.empty{text-align:center;color:#a3998b;padding:22px}details{font-size:12px;margin-top:12px}summary{cursor:pointer;color:#88613e;line-height:1.6}pre{background:#f5f2eb;border-radius:7px;padding:12px;font-size:11px;overflow:auto;margin:8px 0;white-space:pre-wrap;overflow-wrap:anywhere}.account{display:flex;justify-content:space-between;gap:12px;padding:9px;border-bottom:1px solid var(--line);font-size:11px}.history{border-top:1px solid var(--line);margin-top:18px;padding-top:3px}.history-tools{display:flex;justify-content:space-between;align-items:center;gap:12px}.check-grid{display:grid;grid-template-columns:1fr 1fr;gap:0 20px}.alert,.notice{padding:12px 16px;border-radius:8px;margin-bottom:12px;font-size:13px}.alert{background:#f8e6e1;color:#a34537}.notice{background:#edf3ed;color:#48674e}@media(min-width:1700px){.overview.presentation{padding:30px 60px}.overview.presentation .panel{padding:24px}.overview.presentation h1{font-size:36px}.overview.presentation table{font-size:13px}}@media(max-width:1050px){.board-header{align-items:flex-start;flex-direction:column}.summary-grid{grid-template-columns:1fr 1fr}.main-grid{grid-template-columns:1fr}.check-grid{grid-template-columns:1fr}}@media(max-width:600px){.summary-grid{grid-template-columns:1fr}.overview.presentation{padding:16px}h1{font-size:24px}.toolbar{gap:6px}.account{flex-direction:column}}
.overview.presentation .main-grid{grid-template-columns:1fr 1fr 1fr}.overview.presentation .traffic{grid-column:1/-1}.overview.presentation .traffic tbody tr:nth-child(n+5){display:none}.overview.presentation .traffic .hint{margin-bottom:0}.overview.presentation .summary-grid article{padding:12px 18px}.overview.presentation .panel{padding:16px}.overview.presentation .strategy-detail{min-height:85px}.overview.presentation .history{margin-top:12px}@media(max-width:1200px){.overview.presentation .main-grid{grid-template-columns:1fr 1fr}.overview.presentation .traffic{grid-column:auto}}@media(max-width:850px){.overview.presentation .main-grid{grid-template-columns:1fr}}
.sources>.table-wrap{max-height:260px;overflow:auto}.sources th{position:sticky;top:0}.overview.presentation .board-header{margin-bottom:12px}.overview.presentation .panel-heading{margin-bottom:10px}.overview.presentation .cache:has(.result-pair)>.table-wrap{display:none}.overview.presentation .sources>.table-wrap{max-height:220px}.overview.presentation .lifecycle{margin:10px 0}.overview.presentation .lifecycle>div{padding:8px 3px}.overview.presentation .traffic td,.overview.presentation .traffic th{padding:6px 7px}.overview.presentation .notice{padding:8px 12px;font-size:11px}.overview.presentation .panel-heading h2{font-size:18px}
</style>
