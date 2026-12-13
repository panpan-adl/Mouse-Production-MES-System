<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import MainLayout from '@/components/MainLayout.vue'
import { useAuthStore } from '@/stores/auth'
import { canVisit } from '@/utils/permissions'
import { foundationGroups } from '@/utils/foundationNavigation'
import request from '@/utils/request'
import { AlertCircle, CheckCircle, ClipboardCheck, RefreshCw, Search, Settings, FileText } from 'lucide-vue-next'
import { mapExecutionQcInspection, productionTaskApi, qcInspectionApi, type ProductionTask, type QcInspection } from '@/api/mes'

const router = useRouter()
const auth = useAuthStore()
const configurationPath = computed(() => foundationGroups.find(group => group.module === '质量管理')?.keys
  .map(key => `/foundation/${key}`).find(path => canVisit(auth.effectiveRoleId, path) && auth.hasMenu(path)))
const loading = ref(false)
const message = ref('')
const keyword = ref('')
const tasks = ref<ProductionTask[]>([])
const inspections = ref<QcInspection[]>([])
type DocumentInspectionTask = { id: number; code: string; kind: string; warehouse_name: string; pending_batches: number }
const documentInspectionTasks = ref<DocumentInspectionTask[]>([])
const canInspectDocuments = computed(() => [4, 9].includes(Number(auth.effectiveRoleId)))
const releaseSourcesReady = ref(false)
const workOrdersByTask = ref(new Map<number, number>())

const passResults = ['QUALIFIED', 'CONCESSION_ACCEPT']
const abnormalResults = ['UNQUALIFIED', 'REWORK', 'SCRAP']

const passedSourceNos = computed(() => new Set(
  inspections.value
    .filter((item) => passResults.includes(item.result || '') && item.sourceOrderNo)
    .map((item) => item.sourceOrderNo),
))
const passedTaskIds = computed(() => new Set(
  inspections.value
    .filter((item) => passResults.includes(item.result || '') && item.inspectionType === 'PRODUCTION' && item.sourceOrderId)
    .map((item) => Number(item.sourceOrderId)),
))

const pendingTasks = computed(() => {
  const word = keyword.value.trim().toLowerCase()
  return tasks.value
    .filter((task) => Number(task.taskStatus) === 3 && (
      workOrdersByTask.value.has(Number(task.id)) ||
      (!passedSourceNos.value.has(task.taskNo) && !passedTaskIds.value.has(Number(task.id)))
    ))
    .filter((task) => {
      if (!word) return true
      return (
        task.taskNo?.toLowerCase().includes(word) ||
        task.productName?.toLowerCase().includes(word) ||
        task.assignedUserName?.toLowerCase().includes(word)
      )
    })
})

const abnormalInspections = computed(() => {
  const word = keyword.value.trim().toLowerCase()
  return inspections.value
    .filter((item) => item.inspectionType === 'PRODUCTION' && abnormalResults.includes(item.result || ''))
    .filter((item) => {
      if (!word) return true
      return (
        item.inspectionNo?.toLowerCase().includes(word) ||
        item.sourceOrderNo?.toLowerCase().includes(word) ||
        item.handleMethod?.toLowerCase().includes(word)
      )
    })
})

const processedCount = computed(() => inspections.value.filter((item) => item.inspectionType === 'PRODUCTION' && item.result).length)
const passCount = computed(() => inspections.value.filter((item) => item.inspectionType === 'PRODUCTION' && passResults.includes(item.result || '')).length)

onMounted(loadData)

async function loadData() {
  loading.value = true
  message.value = ''
  releaseSourcesReady.value = false
  const errors: string[] = []

  const taskRequest = productionTaskApi.list()
    .then((taskData) => {
      tasks.value = taskData
    })
    .catch((error) => {
      tasks.value = []
      errors.push(`待质检生产任务加载失败：${getErrorMessage(error)}`)
    })

  const inspectionRequest = Promise.all([qcInspectionApi.list(), qcInspectionApi.listExecutionRecords()])
    .then(([legacyData, executionData]) => {
      const taskNos = new Map(tasks.value.map((task) => [Number(task.id), task.taskNo]))
      const unifiedData = executionData.map((record) => {
        const item = mapExecutionQcInspection(record)
        if (record.source_type === 'TASK') item.sourceOrderNo = taskNos.get(Number(record.source_id)) || item.sourceOrderNo
        return item
      })
      inspections.value = [...legacyData, ...unifiedData]
    })
    .catch((error) => {
      inspections.value = []
      errors.push(`质检异常任务加载失败：${getErrorMessage(error)}`)
    })

  const documentRequest = canInspectDocuments.value
    ? request.get<DocumentInspectionTask[]>('/mes/documents/pending-inspections')
      .then((data) => { documentInspectionTasks.value = data })
      .catch((error) => {
        documentInspectionTasks.value = []
        errors.push(`采购和发货质检任务加载失败：${getErrorMessage(error)}`)
      })
    : Promise.resolve()
  const sourceRequest = qcInspectionApi.listProductionReleaseSources()
    .then((sources) => {
      workOrdersByTask.value = new Map(sources.map((source) => [Number(source.id), Number(source.work_order_id)]))
      releaseSourcesReady.value = true
    })
    .catch((error) => { errors.push(`生产质检入口加载失败：${getErrorMessage(error)}`) })
  await Promise.all([taskRequest, inspectionRequest, documentRequest, sourceRequest])
  const taskNos = new Map(tasks.value.map((task) => [Number(task.id), task.taskNo]))
  inspections.value.forEach((item) => {
    if (item.readOnly && item.inspectionType === 'PRODUCTION' && item.sourceOrderId) {
      item.sourceOrderNo = taskNos.get(Number(item.sourceOrderId)) || item.sourceOrderNo
    }
  })
  if (errors.length > 0) {
    message.value = errors.join('；')
  }
  loading.value = false
}

function taskTypeText(type?: number) {
  return ({ 1: '组装', 2: '加工', 3: '包装', 4: '返工' } as Record<number, string>)[Number(type)] || '生产'
}

function resultText(result?: string) {
  return ({
    QUALIFIED: '合格',
    UNQUALIFIED: '不合格',
    CONCESSION_ACCEPT: '让步接收',
    REWORK: '返工',
    SCRAP: '报废',
  } as Record<string, string>)[result || ''] || result || '-'
}

function resultClass(result?: string) {
  if (result === 'REWORK') return 'tag-yellow'
  if (result === 'UNQUALIFIED' || result === 'SCRAP') return 'tag-red'
  return 'tag-gray'
}

function goQualityCheck(task: ProductionTask) {
  const workOrder = workOrdersByTask.value.get(Number(task.id))
  if (workOrder) {
    router.push({
      path: '/manufacturing',
      query: { workOrder: String(workOrder), taskId: String(task.id), taskNo: task.taskNo },
    })
    return
  }
  router.push({
    path: '/quality/check',
    query: task.id ? { taskId: String(task.id), taskNo: task.taskNo } : undefined,
  })
}

function goInspectionRecord(inspection: QcInspection) {
  router.push({
    path: '/quality/check',
    query: inspection.sourceOrderId
      ? { taskId: String(inspection.sourceOrderId), taskNo: inspection.sourceOrderNo }
      : inspection.sourceOrderNo ? { taskNo: inspection.sourceOrderNo } : undefined,
  })
}

function documentInspectionPath(task: DocumentInspectionTask) {
  return {
    path: task.kind === 'PURCHASE_RECEIPT' ? '/purchase/receipts' : '/inventory/shipments',
    query: { inspectionDocument: String(task.id) },
  }
}

function getErrorMessage(error: unknown) {
  return error instanceof Error ? error.message : '接口请求失败'
}
</script>

<template>
  <MainLayout>
    <div class="space-y-6 animate-fadeIn">
      <div class="flex flex-col gap-4 lg:flex-row lg:items-center lg:justify-between">
        <div>
          <p class="text-sm text-gray-500">质量管理 / 待办任务</p>
          <h1 class="mt-1 text-2xl font-bold text-gray-900">质检任务</h1>
          <p class="mt-2 text-gray-500">这里处理“还没形成质检结论”的待检任务，以及返工、不合格、报废等需要继续跟进的异常任务。</p>
        </div>
        <div class="flex flex-wrap items-center gap-3">
          <button v-if="configurationPath" class="btn-secondary" @click="router.push(configurationPath)">
            <Settings class="h-4 w-4" />
            检验与缺陷配置
          </button>
          <button v-if="canVisit(auth.effectiveRoleId, '/quality/standard') && auth.hasMenu('/quality/standard')" class="btn-secondary" @click="router.push('/quality/standard')">
            <FileText class="h-4 w-4" />
            质检标准
          </button>
          <button class="btn-secondary" :disabled="loading" @click="loadData">
            <RefreshCw class="h-4 w-4" :class="{ 'animate-spin': loading }" />
            刷新
          </button>
        </div>
      </div>

      <p v-if="message" class="rounded-xl bg-red-50 px-4 py-3 text-sm text-red-700">{{ message }}</p>

      <section v-if="canInspectDocuments" class="panel">
        <h2 class="mb-4 text-lg font-semibold">待放行采购收货与销售发货</h2>
        <div class="overflow-x-auto">
          <table class="data-table">
            <thead><tr><th>单号</th><th>业务类型</th><th>仓库</th><th>待检批次</th><th>操作</th></tr></thead>
            <tbody>
              <tr v-for="task in documentInspectionTasks" :key="task.id">
                <td>{{ task.code }}</td>
                <td>{{ task.kind === 'PURCHASE_RECEIPT' ? '采购收货' : '销售发货' }}</td>
                <td>{{ task.warehouse_name }}</td>
                <td>{{ task.pending_batches }}</td>
                <td><router-link class="btn-primary" :to="documentInspectionPath(task)">执行检验</router-link></td>
              </tr>
              <tr v-if="!documentInspectionTasks.length"><td colspan="5">{{ loading ? '正在加载…' : '暂无待放行的收货或发货单' }}</td></tr>
            </tbody>
          </table>
        </div>
      </section>

      <div class="grid grid-cols-1 gap-4 md:grid-cols-4">
        <div class="stat-card">
          <p class="stat-label">待质检生产任务</p>
          <p class="stat-value text-yellow-600">{{ pendingTasks.length }}</p>
        </div>
        <div class="stat-card">
          <p class="stat-label">异常待处理</p>
          <p class="stat-value text-red-600">{{ abnormalInspections.length }}</p>
        </div>
        <div class="stat-card">
          <p class="stat-label">已登记生产质检</p>
          <p class="stat-value text-blue-600">{{ processedCount }}</p>
        </div>
        <div class="stat-card">
          <p class="stat-label">通过类生产质检</p>
          <p class="stat-value text-green-600">{{ passCount }}</p>
        </div>
      </div>

      <section class="panel">
        <div class="mb-5 flex flex-col gap-3 lg:flex-row lg:items-center lg:justify-between">
          <div>
            <h2 class="text-lg font-semibold text-gray-900">待质检生产任务</h2>
            <p class="mt-1 text-sm text-gray-500">打开待检任务，填写实测结果。工序放行后，生产进度随之更新。</p>
          </div>
          <label class="relative w-full lg:w-[420px]">
            <Search class="search-icon" />
            <input v-model="keyword" class="input pl-10" placeholder="搜索任务编号、产品或操作工" />
          </label>
        </div>

        <div class="overflow-x-auto">
          <table class="data-table min-w-[900px]">
            <thead>
              <tr>
                <th>任务编号</th>
                <th>产品</th>
                <th>工序</th>
                <th>任务数量</th>
                <th>操作工</th>
                <th>状态</th>
                <th class="quality-action-column"><span class="quality-action-heading">操作</span></th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="loading">
                <td colspan="7" class="empty-cell">正在加载质检任务...</td>
              </tr>
              <tr v-else-if="pendingTasks.length === 0">
                <td colspan="7" class="empty-cell">暂无待质检生产任务</td>
              </tr>
              <tr v-for="task in pendingTasks" v-else :key="task.id">
                <td class="font-medium text-gray-900">{{ task.taskNo }}</td>
                <td>{{ task.productName || '-' }}</td>
                <td>{{ taskTypeText(task.taskType) }}</td>
                <td>{{ task.quantity || 0 }}</td>
                <td>{{ task.assignedUserName || '-' }}</td>
                <td><span class="tag-yellow">待质检</span></td>
                <td class="quality-action-column">
                  <button v-if="canInspectDocuments" class="link-btn quality-action-button" :disabled="!releaseSourcesReady" @click="goQualityCheck(task)">
                    <ClipboardCheck class="h-4 w-4" />
                    {{ workOrdersByTask.has(Number(task.id)) ? '执行检验' : '登记质检' }}
                  </button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <section class="panel">
        <div class="mb-5 flex items-center justify-between">
          <div>
            <h2 class="text-lg font-semibold text-gray-900">异常待处理 / 复检任务</h2>
            <p class="mt-1 text-sm text-gray-500">来源于生产质检记录中的不合格、返工、报废结果，用来提醒后续返工、复检或报废处理。</p>
          </div>
          <AlertCircle class="h-5 w-5 text-red-500" />
        </div>

        <div class="overflow-x-auto">
          <table class="data-table min-w-[900px]">
            <thead>
              <tr>
                <th>质检单号</th>
                <th>来源任务/单据</th>
                <th>检验数量</th>
                <th>不合格数量</th>
                <th>结果</th>
                <th>处理方式</th>
                <th class="quality-action-column"><span class="quality-action-heading">操作</span></th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="loading">
                <td colspan="7" class="empty-cell">正在加载异常任务...</td>
              </tr>
              <tr v-else-if="abnormalInspections.length === 0">
                <td colspan="7" class="empty-cell">暂无异常待处理质检任务</td>
              </tr>
              <tr v-for="item in abnormalInspections" v-else :key="item.id">
                <td class="font-medium text-gray-900">{{ item.inspectionNo }}</td>
                <td>{{ item.sourceOrderNo || '-' }}</td>
                <td>{{ item.sampleQuantity || 0 }}</td>
                <td class="font-semibold text-red-600">{{ item.defectiveQuantity || 0 }}</td>
                <td><span :class="resultClass(item.result)">{{ resultText(item.result) }}</span></td>
                <td>{{ item.handleMethod || '-' }}</td>
                <td class="quality-action-column">
                  <button class="link-btn quality-action-button" @click="goInspectionRecord(item)">
                    <CheckCircle class="h-4 w-4" />
                    查看/处理
                  </button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </div>
  </MainLayout>
</template>

<style scoped>
.data-table th.quality-action-column,
.data-table td.quality-action-column {
  width: 144px;
  min-width: 144px;
  text-align: center;
  vertical-align: middle;
  white-space: nowrap;
}
.quality-action-heading {
  display: inline-block;
  width: 112px;
  text-align: center;
}
.quality-action-button {
  display: inline-flex;
  width: 112px;
  min-height: 32px;
  align-items: center;
  justify-content: center;
  gap: 6px;
  vertical-align: middle;
  white-space: nowrap;
}
.quality-action-button svg { flex-shrink: 0; }
</style>
