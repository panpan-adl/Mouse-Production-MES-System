<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import MainLayout from '@/components/MainLayout.vue'
import { useAuthStore } from '@/stores/auth'
import { productionPlanApi, productionReportApi, productionTaskApi, type ProductionPlan, type ProductionReport, type ProductionTask } from '@/api/mes'
import { BarChart3, CheckCircle, FileText, MousePointer2, RefreshCw } from 'lucide-vue-next'

const auth = useAuthStore()
const plans = ref<ProductionPlan[]>([]), tasks = ref<ProductionTask[]>([]), reports = ref<ProductionReport[]>([])
const loading = ref(false), error = ref('')
const currentUser = computed(() => auth.currentUser)
const pendingTasks = computed(() => tasks.value.filter(item => item.taskStatus === 0))
const stats = computed(() => ({
  plans: plans.value.length,
  running: tasks.value.filter(item => [1, 2, 3].includes(item.taskStatus ?? -1)).length,
  completed: tasks.value.filter(item => item.taskStatus === 4).length,
  reports: reports.value.length,
}))
const planStatus: Record<number, string> = { 0: '待开始', 1: '进行中', 2: '已完成', 3: '已取消' }

async function loadAll() {
  loading.value = true; error.value = ''
  try {
    ;[plans.value, tasks.value, reports.value] = await Promise.all([productionPlanApi.list(), productionTaskApi.list(), productionReportApi.list()])
  } catch (cause) { error.value = cause instanceof Error ? cause.message : '数据加载失败' }
  finally { loading.value = false }
}
onMounted(loadAll)
</script>

<template><MainLayout><div class="p-6 space-y-8">
  <div class="rounded-2xl bg-gradient-to-r from-blue-600 to-blue-700 p-8 text-white flex items-center justify-between gap-4">
    <div class="flex items-center"><div class="w-20 h-20 bg-white/20 rounded-full grid place-items-center mr-6"><MousePointer2 class="w-10 h-10" /></div><div><h1 class="text-3xl font-bold">生产经理工作台</h1><p class="text-blue-100 mt-2">欢迎回来，{{currentUser?.realName}}！以下数据与生产计划、任务和报工记录实时同步。</p><p class="text-blue-200 text-sm mt-1">用户编码：{{currentUser?.userCode}} | 角色：{{currentUser?.roleName}}</p></div></div>
    <button class="rounded-xl bg-white px-4 py-2 text-sm text-blue-700 flex items-center gap-2" :disabled="loading" @click="loadAll"><RefreshCw class="w-4 h-4" :class="{'animate-spin':loading}"/>刷新</button>
  </div>
  <p v-if="error" class="rounded-lg bg-red-50 p-3 text-red-700" role="alert">{{error}}</p>
  <div class="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-4 gap-6">
    <div v-for="card in [{label:'生产计划',value:stats.plans,icon:FileText,color:'text-blue-600'}, {label:'进行中任务',value:stats.running,icon:CheckCircle,color:'text-amber-600'}, {label:'已完成任务',value:stats.completed,icon:CheckCircle,color:'text-green-600'}, {label:'报工记录',value:stats.reports,icon:BarChart3,color:'text-orange-600'}]" :key="card.label" class="bg-white rounded-xl p-6 shadow-sm border border-gray-100 flex items-center justify-between"><div><p class="text-gray-500 text-sm">{{card.label}}</p><p class="text-3xl font-bold text-gray-800 mt-2">{{card.value}}</p></div><component :is="card.icon" class="w-8 h-8" :class="card.color"/></div>
  </div>
  <div class="grid grid-cols-1 lg:grid-cols-2 gap-6">
    <section class="bg-white rounded-xl shadow-sm border"><h2 class="p-6 border-b text-lg font-semibold">最近生产计划</h2><div class="p-6 space-y-3"><div v-for="plan in plans.slice(0,5)" :key="plan.id" class="p-4 bg-gray-50 rounded-xl flex justify-between"><div><p class="font-medium">{{plan.planNo}}</p><p class="text-sm text-gray-500">{{plan.productName||'未命名产品'}} · 计划 {{plan.planQuantity||0}} 件</p></div><span class="text-sm text-blue-700">{{planStatus[plan.planStatus??0]||'未确定'}}</span></div><p v-if="!loading&&!plans.length" class="py-8 text-center text-gray-500">暂无生产计划</p></div></section>
    <section class="bg-white rounded-xl shadow-sm border"><h2 class="p-6 border-b text-lg font-semibold">待分配任务</h2><div class="p-6 space-y-3"><div v-for="task in pendingTasks.slice(0,5)" :key="task.id" class="p-4 bg-amber-50 rounded-xl flex justify-between"><div><p class="font-medium">{{task.taskNo}}</p><p class="text-sm text-gray-500">{{task.productName||'未命名产品'}} · {{task.quantity||0}} 件</p></div><span class="text-sm text-amber-700">待派发</span></div><p v-if="!loading&&!pendingTasks.length" class="py-8 text-center text-gray-500">暂无待分配任务</p></div></section>
  </div>
</div></MainLayout></template>
