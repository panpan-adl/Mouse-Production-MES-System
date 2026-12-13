<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import KnowledgeGraphCanvas from '@/components/KnowledgeGraphCanvas.vue'
import request from '@/utils/request'

interface WorkOrder { id: number; code: string; status: string }
interface Task { id: number; code: string; sequence: number; operationCode: string; operationName: string; status: number }
interface Snapshot { workOrder: WorkOrder; tasks: Task[]; importedAt: string | null }
interface Comparison { mysql: Snapshot; neo4j: Snapshot | null; matches: boolean }

const orders = ref<WorkOrder[]>([])
const code = ref('')
const loading = ref(false)
const error = ref('')
const result = ref<Comparison>()
const selected = ref('')
const snapshots = computed(() => [
  { title: 'MySQL 源数据', data: result.value?.mysql },
  { title: 'Neo4j 已导入快照', data: result.value?.neo4j },
])
const facts = computed(() => {
  const snapshot = result.value?.neo4j
  return snapshot?.tasks.slice(0, 24).map(task => ({
    source: `工单 ${snapshot.workOrder.code}`, target: task.code, relation: '包含工序任务',
    quote: task.operationName, chunkId: String(task.id),
  })) ?? []
})
const related = computed(() => selected.value
  ? facts.value.filter(fact => fact.source === selected.value || fact.target === selected.value)
  : [])

function taskStatus(status: number) {
  return ({ 0: '待领取', 1: '进行中', 2: '已完成', 3: '已暂停' } as Record<number, string>)[status] ?? status
}

async function inspect(importGraph = false) {
  const workOrderCode = code.value.trim()
  if (!workOrderCode || loading.value) return
  loading.value = true
  error.value = ''
  selected.value = ''
  result.value = undefined
  const options = { params: { code: workOrderCode }, timeout: 65000 }
  try {
    result.value = importGraph
      ? await request.post<Comparison>('/knowledge/business-graph/import', null, options)
      : await request.get<Comparison>('/knowledge/business-graph', options)
  } catch (cause: any) {
    error.value = cause.message
  } finally {
    loading.value = false
  }
}

onMounted(async () => {
  loading.value = true
  try {
    orders.value = await request.get<WorkOrder[]>('/knowledge/business-graph/work-orders')
    code.value = orders.value[0]?.code ?? ''
  } catch (cause: any) {
    error.value = cause.message
  } finally {
    loading.value = false
  }
  if (code.value) await inspect()
})
</script>

<template>
  <section class="business-graph">
    <h2>MES 工单与工序图谱</h2>
    <p>选择或输入工单号，比较 MySQL 中的工单与工序任务和 Neo4j 中的已导入快照。业务更新后可重新导入。</p>
    <form class="controls" @submit.prevent="inspect()">
      <label>工单号
        <input v-model="code" list="mes-work-order-codes" maxlength="80" required :disabled="loading" autocomplete="off" />
      </label>
      <datalist id="mes-work-order-codes">
        <option v-for="order in orders" :key="order.id" :value="order.code" />
      </datalist>
      <button :disabled="loading || !code.trim()">查询对照</button>
      <button type="button" class="import" :disabled="loading || !code.trim()" @click="inspect(true)">从 MySQL 导入 Neo4j</button>
    </form>
    <p v-if="loading" role="status">正在处理工单图谱…</p>
    <p v-if="error" class="graph-error" role="alert">{{ error }}</p>
    <p v-else-if="!loading && !result && !orders.length">MySQL 暂无可选工单。可在生产模块创建工单后回到这里查询。</p>
    <template v-if="result">
      <p role="status" class="comparison-status">
        {{ !result.neo4j ? '此工单尚未导入' : result.matches ? '两库的工单状态与工序任务一致' : '源数据已有变更，可重新导入更新快照' }}
        <template v-if="result.neo4j?.importedAt"> · 导入于 {{ new Date(result.neo4j.importedAt).toLocaleString('zh-CN') }}</template>
      </p>
      <div class="snapshots">
        <section v-for="snapshot in snapshots" :key="snapshot.title" class="snapshot">
          <h3>{{ snapshot.title }}</h3>
          <template v-if="snapshot.data">
            <p>{{ snapshot.data.workOrder.code }} · {{ snapshot.data.workOrder.status }} · {{ snapshot.data.tasks.length }} 个工序任务</p>
            <div v-if="snapshot.data.tasks.length" class="task-table">
              <table>
                <thead><tr><th>顺序</th><th>任务编号</th><th>工序</th><th>状态</th></tr></thead>
                <tbody>
                  <tr v-for="task in snapshot.data.tasks" :key="task.id">
                    <td>{{ task.sequence }}</td><td>{{ task.code }}</td>
                    <td>{{ [task.operationCode, task.operationName].filter(Boolean).join(' · ') || '—' }}</td>
                    <td>{{ taskStatus(task.status) }}</td>
                  </tr>
                </tbody>
              </table>
            </div>
            <p v-else>此工单暂无工序任务。</p>
          </template>
          <p v-else>等待导入。</p>
        </section>
      </div>
      <section v-if="facts.length" class="graph">
        <h3>Neo4j 节点与关系</h3>
        <p v-if="(result.neo4j?.tasks.length ?? 0) > 24">图中显示前 24 个工序任务。完整数据见上表。</p>
        <KnowledgeGraphCanvas :facts="facts" :highlighted="related" :selected="selected" :zoom="1"
          label="MES 工单与工序图谱" @node="selected=$event" @edge="selected=$event.target" />
        <ul v-if="related.length" class="details">
          <li v-for="fact in related" :key="fact.chunkId">{{ fact.source }} → {{ fact.relation }} → {{ fact.target }} {{ fact.quote }}</li>
        </ul>
      </section>
    </template>
  </section>
</template>

<style scoped>
.business-graph { margin-top: 1rem; padding: 1.25rem; border: 1px solid var(--knowledge-line); border-radius: 12px; background: var(--knowledge-paper, white); }
h2, h3 { font-weight: 700; }
h2 { font-size: 1.25rem; }
p { margin: .5rem 0; }
.controls, .snapshots { display: flex; gap: .75rem; flex-wrap: wrap; }
.controls { align-items: end; margin: 1rem 0; }
.controls label { display: grid; gap: .25rem; }
input, button { border: 1px solid var(--knowledge-line); border-radius: 6px; background: white; padding: .5rem .75rem; }
button.import { background: var(--knowledge-accent, #91662e); color: white; }
button:disabled { opacity: .55; cursor: not-allowed; }
.snapshot { flex: 1 1 23rem; min-width: 0; padding: .75rem; border: 1px solid var(--knowledge-line); border-radius: 8px; }
.task-table { overflow-x: auto; }
table { width: 100%; text-align: left; }
th, td { padding: .45rem .35rem; border-bottom: 1px solid var(--knowledge-line); }
.graph { margin-top: 1rem; }
.graph h3 { margin-bottom: .5rem; }
.details { margin: .75rem 0 0 1rem; list-style: disc; }
.graph-error { color: #a12e29; }
.comparison-status { font-weight: 600; }
</style>
