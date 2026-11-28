<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import MainLayout from '@/components/MainLayout.vue'
import { useAuthStore } from '@/stores/auth'
import { customerApi, orderApi, type Customer, type Order } from '@/api/mes'
import { CheckCircle, Clock, FileText, RefreshCw, Users } from 'lucide-vue-next'
const auth=useAuthStore(), currentUser=computed(()=>auth.currentUser)
const customers=ref<Customer[]>([]), orders=ref<Order[]>([]), loading=ref(false), error=ref('')
const monthKey=new Date().toISOString().slice(0,7)
const monthlyOrders=computed(()=>orders.value.filter(o=>(o.orderDate||'').slice(0,7)===monthKey))
const activeOrders=computed(()=>orders.value.filter(o=>o.orderStatus!==4))
const amount=computed(()=>activeOrders.value.reduce((sum,o)=>sum+Number(o.totalAmount||0),0))
const pending=computed(()=>orders.value.filter(o=>o.orderStatus===0))
const statusText:Record<number,string>={0:'待确认',1:'已确认',2:'生产中',3:'已完成',4:'已取消'}
function money(v:number){return `¥${v.toLocaleString('zh-CN',{minimumFractionDigits:0,maximumFractionDigits:2})}`}
function customerOrderCount(name:string){return orders.value.filter(o=>o.customerName===name).length}
async function loadAll(){loading.value=true;error.value='';try{[customers.value,orders.value]=await Promise.all([customerApi.list(),orderApi.list()])}catch(e){error.value=e instanceof Error?e.message:'数据加载失败'}finally{loading.value=false}}
onMounted(loadAll)
</script>
<template><MainLayout><div class="p-6 space-y-8">
<div class="rounded-2xl bg-gradient-to-r from-teal-600 to-teal-700 p-8 text-white flex items-center justify-between"><div class="flex items-center"><div class="w-20 h-20 bg-white/20 rounded-full grid place-items-center mr-6"><FileText class="w-10 h-10"/></div><div><h1 class="text-3xl font-bold">销售专员工作台</h1><p class="text-teal-100 mt-2">欢迎回来，{{currentUser?.realName}}！以下数据与客户及销售订单实时同步。</p><p class="text-teal-200 text-sm mt-1">用户编码：{{currentUser?.userCode}} | 角色：{{currentUser?.roleName}}</p></div></div><button class="rounded-xl bg-white px-4 py-2 text-teal-700 flex gap-2" @click="loadAll"><RefreshCw class="w-4 h-4" :class="{'animate-spin':loading}"/>刷新</button></div>
<p v-if="error" class="bg-red-50 text-red-700 p-3 rounded-lg">{{error}}</p>
<div class="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-4 gap-6"><div v-for="c in [{l:'客户数量',v:customers.length,i:Users},{l:'本月订单',v:monthlyOrders.length,i:FileText},{l:'有效订单金额',v:money(amount),i:CheckCircle},{l:'待确认订单',v:pending.length,i:Clock}]" :key="c.l" class="bg-white rounded-xl p-6 border shadow-sm flex justify-between"><div><p class="text-gray-500 text-sm">{{c.l}}</p><p class="text-3xl font-bold mt-2">{{c.v}}</p></div><component :is="c.i" class="w-7 h-7 text-teal-600"/></div></div>
<div class="grid lg:grid-cols-2 gap-6"><section class="bg-white rounded-xl border shadow-sm"><h2 class="p-6 border-b font-semibold text-lg">最近客户订单</h2><div class="p-6 space-y-3"><div v-for="o in orders.slice(0,5)" :key="o.id" class="p-4 bg-gray-50 rounded-xl flex justify-between"><div><p class="font-medium">{{o.orderNo}}</p><p class="text-sm text-gray-500">{{o.customerName}} · {{o.productName}} {{o.quantity||0}} 件</p></div><span class="text-sm text-teal-700">{{statusText[o.orderStatus??0]||'未确定'}}</span></div><p v-if="!loading&&!orders.length" class="py-8 text-center text-gray-500">暂无销售订单</p></div></section>
<section class="bg-white rounded-xl border shadow-sm"><h2 class="p-6 border-b font-semibold text-lg">客户档案</h2><div class="p-6 space-y-3"><div v-for="c in customers.slice(0,5)" :key="c.id" class="p-4 bg-gray-50 rounded-xl"><p class="font-medium">{{c.customerName}}</p><p class="text-sm text-gray-500 mt-1">联系人：{{c.contactPerson||'未填写'}} · {{c.phone||'未填写电话'}}</p><p class="text-sm text-gray-500">关联订单：{{customerOrderCount(c.customerName)}} 笔</p></div><p v-if="!loading&&!customers.length" class="py-8 text-center text-gray-500">暂无客户档案</p></div></section></div>
</div></MainLayout></template>
