<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import MainLayout from '@/components/MainLayout.vue'
import { useAuthStore } from '@/stores/auth'
import { purchaseOrderApi, supplierApi, type PurchaseOrder, type Supplier } from '@/api/mes'
import { CheckCircle, FileText, RefreshCw, ShoppingCart, Users } from 'lucide-vue-next'
const auth=useAuthStore(), currentUser=computed(()=>auth.currentUser)
const orders=ref<PurchaseOrder[]>([]), suppliers=ref<Supplier[]>([]), loading=ref(false), error=ref('')
const pending=computed(()=>orders.value.filter(o=>o.status==='SUBMITTED'))
const completed=computed(()=>orders.value.filter(o=>o.status==='COMPLETED'))
const statusText:Record<string,string>={DRAFT:'草稿',SUBMITTED:'待审批',APPROVED:'已审批',PARTIAL_RECEIVED:'部分收货',COMPLETED:'已完成',CANCELLED:'已取消'}
async function loadAll(){loading.value=true;error.value='';try{[orders.value,suppliers.value]=await Promise.all([purchaseOrderApi.list(),supplierApi.list()])}catch(e){error.value=e instanceof Error?e.message:'数据加载失败'}finally{loading.value=false}}
onMounted(loadAll)
</script>
<template><MainLayout><div class="p-6 space-y-8">
<div class="rounded-2xl bg-gradient-to-r from-cyan-600 to-cyan-700 p-8 text-white flex items-center justify-between"><div class="flex items-center"><div class="w-20 h-20 bg-white/20 rounded-full grid place-items-center mr-6"><ShoppingCart class="w-10 h-10"/></div><div><h1 class="text-3xl font-bold">采购专员工作台</h1><p class="text-cyan-100 mt-2">欢迎回来，{{currentUser?.realName}}！以下数据与采购订单和供应商档案实时同步。</p></div></div><button class="rounded-xl bg-white px-4 py-2 text-cyan-700 flex gap-2" @click="loadAll"><RefreshCw class="w-4 h-4" :class="{'animate-spin':loading}"/>刷新</button></div>
<p v-if="error" class="bg-red-50 text-red-700 p-3 rounded-lg">{{error}}</p>
<div class="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-4 gap-6"><div v-for="c in [{l:'采购订单',v:orders.length,i:ShoppingCart},{l:'供应商',v:suppliers.length,i:Users},{l:'待审批',v:pending.length,i:FileText},{l:'已完成',v:completed.length,i:CheckCircle}]" :key="c.l" class="bg-white rounded-xl p-6 border shadow-sm flex justify-between"><div><p class="text-gray-500 text-sm">{{c.l}}</p><p class="text-3xl font-bold mt-2">{{c.v}}</p></div><component :is="c.i" class="w-7 h-7 text-cyan-600"/></div></div>
<div class="grid lg:grid-cols-2 gap-6"><section class="bg-white rounded-xl border shadow-sm"><h2 class="p-6 border-b font-semibold text-lg">最近采购订单</h2><div class="p-6 space-y-3"><div v-for="o in orders.slice(0,5)" :key="o.id" class="p-4 bg-gray-50 rounded-xl flex justify-between"><div><p class="font-medium">{{o.poNo}}</p><p class="text-sm text-gray-500">金额：¥{{Number(o.totalAmount||0).toLocaleString()}}</p></div><span class="text-sm text-cyan-700">{{statusText[o.status||'']||o.status||'未确定'}}</span></div><p v-if="!loading&&!orders.length" class="py-8 text-center text-gray-500">暂无采购订单</p></div></section>
<section class="bg-white rounded-xl border shadow-sm"><h2 class="p-6 border-b font-semibold text-lg">供应商档案</h2><div class="p-6 space-y-3"><div v-for="s in suppliers.slice(0,5)" :key="s.id" class="p-4 bg-gray-50 rounded-xl"><p class="font-medium">{{s.supplierName}}</p><p class="text-sm text-gray-500 mt-1">联系人：{{s.contactPerson||'未填写'}} · {{s.contactPhone||'未填写电话'}}</p></div><p v-if="!loading&&!suppliers.length" class="py-8 text-center text-gray-500">暂无供应商</p></div></section></div>
</div></MainLayout></template>
