<script setup lang="ts">
import { useFormDrafts } from '@/composables/useFormDrafts'
import { computed,onMounted,onBeforeUnmount,reactive,ref,watch,provide } from 'vue'
import { useRoute } from 'vue-router'
import MainLayout from '@/components/MainLayout.vue'
import PurchaseNavigation from '@/components/PurchaseNavigation.vue'
import QueryTable from '@/components/QueryTable.vue'
import TablePagination from '@/components/TablePagination.vue'
import { usePagination } from '@/composables/usePagination'
import ProductionGantt from '@/components/ProductionGantt.vue'

import request from '@/utils/request'
import { useAuthStore } from '@/stores/auth'
import { canVisit } from '@/utils/permissions'
import { warehouseDocumentPaths } from '@/utils/warehouseNavigation'
import { barcodeSvg } from '@/utils/barcode'
import QRCode from 'qrcode'
type Row=Record<string,any>
const props=defineProps<{ embedded?: boolean; initialTab?: string; formOnly?: boolean }>()
const emit=defineEmits<{close:[];created:[id:number]}>()
const route=useRoute()
const dedicated=computed(()=>Boolean(route.meta.mesTab||props.initialTab))
const documentFilter=ref('')
const groupedKinds=computed(()=>(Array.isArray(route.meta.documentKinds)?route.meta.documentKinds as string[]:[]).filter(kind=>canVisit(Number(auth.effectiveRoleId),warehouseDocumentPaths[kind])&&auth.hasMenu(warehouseDocumentPaths[kind])))
const dedicatedKind=computed(()=>String(route.meta.documentKind||'')||(['/inventory/in','/inventory/out'].includes(route.path)?documentFilter.value:''))
const pageTitle=computed(()=>String(route.meta.title||'MES运营中心'))
const pageDescription=computed(()=>String(route.meta.description||'连接计划、生产与交付，让每一道工序有迹可循。'))
const ready=ref(false),createdWork=ref<number>()
const auth=useAuthStore(),role=computed(()=>Number(auth.effectiveRoleId))
const allTabs=[['work-orders','制造工单与备货',[1,2,3,4,5]],['planning','排产与甘特图',[1,2,3,4,8]],['reports','报工单与审批',[1,2,3,4,5]],['calendar','排班日历',[]],['rotations','自动轮班',[1,2]],['checks','到期点检保养',[1,2,8]],['nonconformities','不合格与返工',[1,2,3,4,5]],['line-stock','工单线边库存',[1,2,3,4,5,6,10]],['documents','仓储单据与退货',[1,2,4,5,6,7,10]],['packages','装箱与追溯',[1,2,5,7]],['alerts','库存预警',[1,2,5,6,10]],['notices','真实通知公告',[]],['barcode','生产要素赋码',[]],['monitor','服务与数据监控',[11]],['sessions','在线用户',[11]],['jobs','后台定时任务',[11]],['cache','缓存监控',[11]]] as const
const tabs=computed(()=>allTabs.filter(t=>role.value===9||!(t[2] as readonly number[]).length||(t[2] as readonly number[]).includes(role.value)))
const initialRequestedTab=String(props.initialTab||route.meta.mesTab||route.query.tab||'')
const tab=ref<string>(tabs.value.some(t=>t[0]===initialRequestedTab)?initialRequestedTab:tabs.value[0]?.[0]||'calendar'),rows=ref<Row[]>([]),detail=ref<Row[]>([]),selected=ref<Row>(),lookup=reactive<Record<string,Row[]>>({})
const error=ref(''),message=ref(''),busy=ref(false),modal=ref(''),form=reactive<Row>({}),docLines=ref<Row[]>([]),barcodeImage=ref(''),images=ref<string[]>([])
const qrImage=ref(''),qrContent=ref('')
provide('warehouseInbound', {
  selected: documentFilter,
  disabled: computed(()=>busy.value||!ready.value),
  select: (kind: string) => {
    if(busy.value||!ready.value||kind===documentFilter.value||(kind&&!groupedKinds.value.includes(kind)))return
    documentFilter.value=kind;modal.value='';message.value='';load()
  },
})
const calendarMonth=ref(`${new Date().getFullYear()}-${String(new Date().getMonth()+1).padStart(2,'0')}`)
const calendarDays=computed(()=>{
  if(tab.value!=='calendar')return []
  const [year,month]=calendarMonth.value.split('-').map(Number),first=new Date(year,month-1,1),start=new Date(year,month-1,1-(first.getDay()+6)%7)
  return Array.from({length:42},(_,index)=>{const date=new Date(start.getFullYear(),start.getMonth(),start.getDate()+index),end=new Date(date.getFullYear(),date.getMonth(),date.getDate()+1);return {key:`${date.getFullYear()}-${date.getMonth()+1}-${date.getDate()}`,day:date.getDate(),current:date.getMonth()===month-1,events:rows.value.filter(r=>new Date(r.start_at)<end&&new Date(r.end_at)>date)}})
})
const names:Row={good_quantity:'报工合格数',bad_quantity:'报工不良数',report_time:'实际报工时间',reporter_name:'报工人',approver_name:'确认人',approval_note:'驳回原因',business_date:'业务日期',id:'编号',code:'单号',kind:'业务类型',status:'状态',warehouse_name:'仓库',actor_name:'经办人',source_id:'来源编号',reason:'原因',created_at:'创建时间',posted_at:'过账时间',material_code:'物料编码',material_name:'物料名称',material_id:'物料编号',quantity:'数量',unit:'单位',lot_no:'批次',work_order_code:'工单',work_order_id:'工单编号',task_no:'任务编号',task_status:'任务状态',operation_name:'工序',station_name:'工作站',assigned_user_name:'负责人',start_at:'开始时间',end_at:'结束时间',due_date:'应执行日期',equipment_name:'设备',name:'名称',standard:'执行标准',owner_name:'执行人',team_name:'班组',real_name:'成员',inspection_code:'检验单',decision:'处置方式',rework_status:'返工状态',title:'标题',content:'内容',createdAt:'发布时间',isRead:'已读',safety_stock:'安全库存',max_stock:'最高库存',alert:'预警',customer_name:'客户',order_no:'订单',length_mm:'长mm',width_mm:'宽mm',height_mm:'高mm',net_weight:'净重',gross_weight:'毛重',parent_id:'父箱',enabled:'启用状态',interval_seconds:'执行间隔秒',last_run:'上次执行',role:'岗位',ttl_seconds:'会话剩余秒数',box_code:'包装箱',qc_status:'质检状态',document_id:'单据编号',inventory_id:'库存编号',approved_by:'处置人',completed_at:'完成时间'}
const visibleCols=computed(()=>{const hidden=['results','actor_id','owner_id','station_id','operation_id','inspection_id','task_id','nc_id','rework_id','record_id','plan_id','source_line_id','location_id','lot_id','created_by'];return rows.value.length?Object.keys(rows.value[0]).filter(k=>!hidden.includes(k)&&names[k]).map(k=>({key:k,label:names[k]})):[]})
const tableRows=computed<Row[]>(()=>rows.value.map(r=>({...Object.fromEntries(Object.entries(r).map(([k,v])=>[k,k==='task_status'?['待领取','已派发','生产中','待质检','完成','取消'][Number(v)]:v])),source_display:['LINE_ISSUE','LINE_RETURN','PRODUCTION_RECEIPT'].includes(r.kind)?(lookup.workOrders||[]).find(w=>Number(w.id)===Number(r.source_id))?.code||'工单 #'+r.source_id:r.kind==='SALES_SHIPMENT'?(lookup.orders||[]).find(o=>Number(o.id)===Number(r.source_id))?.orderNo||'订单 #'+r.source_id:r.source_id})))
const documentDetailOpen = ref(false), documentDetailBusy = ref(false), documentDetailError = ref('')
const purchaseColumns = [
  {key:'code',label:'单号'}, {key:'source_id',label:'来源编号'}, {key:'status',label:'状态'},
  {key:'reason',label:'原因'}, {key:'created_at',label:'创建时间'}, {key:'posted_at',label:'过账时间'},
  {key:'business_date',label:'业务日期'}, {key:'warehouse_name',label:'仓库'}, {key:'actor_name',label:'经办人'},
]
async function viewDocument(row: Row) {
  selected.value = row; detail.value = []; documentDetailError.value = ''; documentDetailOpen.value = true; documentDetailBusy.value = true
  try { detail.value = await request.get<Row[]>(`/mes/documents/${row.id}/lines`) }
  catch (e: any) { documentDetailError.value = e.message || '单据详情加载失败，请重试' }
  finally { documentDetailBusy.value = false }
}
const warehouseDocuments = computed(() => tab.value==='documents' && route.path.startsWith('/inventory/'))
const fittedDocuments = computed(() => purchaseDocuments.value || warehouseDocuments.value)
const warehouseColumns = [
  {key:'code',label:'单号'}, {key:'kind',label:'业务类型'}, {key:'name',label:'名称'},
  {key:'status',label:'状态'}, {key:'source_display',label:'来源工单 / 订单'}, {key:'warehouse_name',label:'仓库'},
  {key:'business_date',label:'业务日期'}, {key:'reason',label:'备注'},
]
const purchaseDocuments = computed(() => ['/purchase/receipts','/purchase/returns'].includes(route.path))
const { page, pageSize, total, items: pageRows } = usePagination(tableRows)
const can=(...roles:number[])=>role.value===9||roles.includes(role.value)
const sourceOptions=computed<Row[]>(()=>{
  if(form.kind?.startsWith('PURCHASE'))return (lookup.purchases||[]).filter(p=>['APPROVED','PARTIAL_RECEIVED','COMPLETED'].includes(p.status)&&(!form.supplier_id||Number(p.supplier_id)===Number(form.supplier_id)))
  if(form.kind?.startsWith('SALES'))return lookup.orders||[]
  if(form.kind==='LINE_ISSUE')return (lookup.workOrders||[]).filter(w=>['CREATED','IN_PROGRESS'].includes(w.status))
  if(form.kind==='LINE_RETURN')return (lookup.workOrders||[]).filter(w=>(lookup.line||[]).some(l=>Number(l.work_order_id)===Number(w.id)&&Number(l.quantity)>0))
  if(form.kind==='PRODUCTION_RECEIPT')return (lookup.workOrders||[]).filter(w=>w.status==='PRODUCTION_COMPLETED'&&(lookup.line||[]).some(l=>Number(l.work_order_id)===Number(w.id)&&l.lot_no===`FG-MO-${w.id}`&&Number(l.quantity)>0))
  return lookup.workOrders||[]
})
const sourceLabel=computed(()=>['LINE_ISSUE','LINE_RETURN','PRODUCTION_RECEIPT'].includes(form.kind)?'生产工单':form.kind?.startsWith('PURCHASE')?'原采购单':'销售订单')
const availableWarehouses=computed(()=>(lookup.warehouses||[]).filter(w=>w.warehouse_code!=='WH-A100-LINE'))
const isStockOut=computed(()=>['LINE_ISSUE','PURCHASE_RETURN','SALES_SHIPMENT'].includes(form.kind))
const outboundStock=computed<Row[]>(()=>(lookup.stock||[]).filter(stock=>{
 if(Number(stock.quantity)<=0||!Number(stock.lot_id)||!availableWarehouses.value.some(w=>Number(w.id)===Number(stock.warehouse_id)))return false
 if(form.kind==='SALES_SHIPMENT')return (lookup.workOrders||[]).some(w=>Number(w.order_id)===Number(form.source_id)&&w.status==='PRODUCTION_COMPLETED'&&stock.lot_no===`FG-MO-${w.id}`)
 return true
}))
function stockedWarehouses(line:Row){return availableWarehouses.value.filter(w=>outboundStock.value.some(s=>Number(s.material_id)===Number(line.material_id)&&Number(s.warehouse_id)===Number(w.id)))}
const materialOptions=computed<Row[]>(()=>{
 let ids:number[]|undefined
 if(form.kind==='LINE_ISSUE')ids=(lookup.workMaterials||[]).filter(m=>Number(m.unissued_quantity)>0).map(m=>Number(m.material_id))
 if(form.kind==='LINE_RETURN')ids=(lookup.line||[]).filter(l=>Number(l.work_order_id)===Number(form.source_id)&&Number(l.quantity)>0&&!(String(l.lot_no||'').startsWith('FG-MO-')||String(l.lot_no||'').startsWith('WIP-MO-'))).map(l=>Number(l.material_id))
 if(['PURCHASE_RETURN','SALES_RETURN'].includes(form.kind))ids=(lookup.returnLots||[]).map(m=>Number(m.material_id))
 if(form.kind==='PRODUCTION_RECEIPT')ids=(lookup.line||[]).filter(l=>Number(l.work_order_id)===Number(form.source_id)&&l.lot_no===`FG-MO-${form.source_id}`&&Number(l.quantity)>0).map(l=>Number(l.material_id))
 const options=(lookup.materials||[]).filter(m=>(!ids||ids.includes(Number(m.id)))&&(!['LINE_ISSUE','SALES_SHIPMENT'].includes(form.kind)||outboundStock.value.some(s=>Number(s.material_id)===Number(m.id))))
 if(['LINE_RETURN','PRODUCTION_RECEIPT'].includes(form.kind))for(const id of new Set(ids||[])){if(!options.some(m=>Number(m.id)===id)){const stock=(lookup.line||[]).find(l=>Number(l.material_id)===id);if(stock)options.push({...stock,id})}}
 return options
})
const producibleProducts=computed(()=>(lookup.products||[]).filter(p=>(lookup['bom-versions']||[]).some(b=>Number(b.product_id)===Number(p.id))&&(lookup.routes||[]).some(r=>Number(r.product_id)===Number(p.id))))
const packageStock=computed(()=>(lookup.stock||[]).filter(s=>[2,3].includes(Number(s.material_type))&&Number(s.quantity)>0&&availableWarehouses.value.some(w=>Number(w.id)===Number(s.warehouse_id))))
const packageOrders=computed(()=>(lookup.orders||[]).filter(o=>Number(o.customerId||o.customer_id)===Number(form.customer_id)||(lookup.customers||[]).some(c=>Number(c.id)===Number(form.customer_id)&&c.customer_name===(o.customerName||o.customer_name))))
const sourceName=(r:Row)=>[r.po_no||r.poNo||r.orderNo||r.order_no||r.code||r.id,r.supplier_name||r.product_name||''].filter(Boolean).join(' · ')
const lotOptions=(l:Row)=>{
  let source:Row[]=[]
  if(['PURCHASE_RETURN','SALES_RETURN'].includes(form.kind))source=(lookup.returnLots||[]).map(s=>({...s,quantity:form.kind==='PURCHASE_RETURN'?Math.min(Number(s.quantity),(lookup.stock||[]).filter(i=>Number(i.warehouse_id)===Number(form.warehouse_id)&&Number(i.material_id)===Number(s.material_id)&&Number(i.lot_id)===Number(s.lot_id)).reduce((a,i)=>a+Number(i.quantity),0)):s.quantity}))
  else if(['PRODUCTION_RECEIPT','LINE_RETURN'].includes(form.kind))source=(lookup.line||[]).filter(s=>Number(s.work_order_id)===Number(form.source_id))
  else source=(['LINE_ISSUE','SALES_SHIPMENT'].includes(form.kind)?outboundStock.value:(lookup.stock||[])).filter(s=>Number(s.warehouse_id)===Number(form.warehouse_id))
  const lots=new Map<number,Row>();for(const s of source.filter(s=>Number(s.material_id)===Number(l.material_id)&&Number(s.quantity)>0)){const old=lots.get(Number(s.lot_id));lots.set(Number(s.lot_id),{...s,quantity:Number(s.quantity)+Number(old?.quantity||0)})}return [...lots.values()]
}
const docKinds:Row={PURCHASE_RECEIPT:'采购分批入库',PURCHASE_RETURN:'供应商退货',PRODUCTION_RECEIPT:'产成品分批入库',SALES_SHIPMENT:'销售分批发货',SALES_RETURN:'销售退货',LINE_ISSUE:'生产领料/补领',LINE_RETURN:'生产退料'}
async function run(action:()=>Promise<any>){if(busy.value)return;busy.value=true;error.value='';try{await action();message.value='操作成功';await lookups();await load();if(createdWork.value){createdWork.value=undefined;message.value='生产工单已创建，填写窗口已关闭；可新增领料单并选择该工单继续办理领料'}}catch(e:any){error.value=e.message}finally{busy.value=false}}
async function load(){error.value='';detail.value=[];selected.value=undefined;try{
  if(tab.value==='barcode'){rows.value=[];return}
  if(['monitor','cache'].includes(tab.value)){const monitor=await request.get<Row>(`/mes/${tab.value}`);rows.value=Object.entries(monitor).map(([name,value])=>({name,content:typeof value==='object'?JSON.stringify(value):String(value)}));return}
  const data=await request.get<Row[]>(tab.value==='work-orders'?'/fulfillment/work-orders':tab.value==='rotations'?'/foundation/rotations':`/mes/${tab.value}`);rows.value=tab.value==='documents'&&dedicatedKind.value?data.filter(d=>d.kind===dedicatedKind.value&&(!route.query.sourceId||Number(d.source_id)===Number(route.query.sourceId))):Array.isArray(route.meta.documentKinds)?data.filter(d=>groupedKinds.value.includes(d.kind)&&(!documentFilter.value||d.kind===documentFilter.value)):data
}catch(e:any){error.value=e.message;rows.value=[]}}
async function lookups(){await Promise.all(['materials','products','warehouses','stations','qc-templates','qc-items','qc-lines','defects','users','bom-versions','routes','units','roles','suppliers'].map(async k=>lookup[k]=await request.get<Row[]>(`/foundation/${k}`)));if(can(1,2,3))lookup.planning=await request.get<Row[]>('/mes/planning');lookup.people=await request.get<Row[]>('/mes/assignable-people?role=3');lookup.locations=await request.get<Row[]>('/fulfillment/locations');lookup.stock=await request.get<Row[]>('/fulfillment/stock');lookup.orders=await request.get<Row[]>('/orders');lookup.customers=await request.get<Row[]>('/foundation/customers');lookup.workOrders=await request.get<Row[]>('/fulfillment/work-orders');lookup.purchases=await request.get<Row[]>('/fulfillment/purchases');if(can(1,2,3,4,5,6,10))lookup.line=await request.get<Row[]>('/mes/line-stock')}
function open(kind:string,row?:Row){error.value='';selected.value=row;Object.keys(form).forEach(k=>delete form[k]);form.id=row?.id;modal.value=kind
  if(kind==='dispatch')Object.assign(form,{station_id:row?.station_id,owner_id:lookup.people?.find(r=>r.roleId===3)?.id,start_at:new Date(Date.now()-new Date().getTimezoneOffset()*60000).toISOString().slice(0,16),end_at:new Date(Date.now()+Number(auth.settings.DEFAULT_DURATION_MINUTES||60)*60000-new Date().getTimezoneOffset()*60000).toISOString().slice(0,16)})
  if(kind==='work')Object.assign(form,{product_id:producibleProducts.value[0]?.id||'',order_id:'',quantity:1})
  if(kind==='item')Object.assign(form,{inventory_id:'',quantity:1})
  if(kind==='package')Object.assign(form,{customer_id:'',order_id:'',length_mm:100,width_mm:100,height_mm:100,net_weight:1,gross_weight:1.2})
  if(kind==='work'||kind==='decompose')form.owner_id=lookup.people?.find(p=>p.roleId===3)?.id
  if(kind==='report')Object.assign(form,{task_id:'',reporter_id:auth.currentUser?.id,good_quantity:1,bad_quantity:0,report_time:new Date(Date.now()-new Date().getTimezoneOffset()*60000).toISOString().slice(0,16)})
  if(kind==='document'){form.source_id='';form.warehouse_id=availableWarehouses.value[0]?.id||'';form.name=docKinds[dedicatedKind.value||documentFilter.value||groupedKinds.value[0]||'PURCHASE_RECEIPT']+'单';form.business_date=new Date(Date.now()-new Date().getTimezoneOffset()*60000).toISOString().slice(0,10);form.kind=dedicatedKind.value||documentFilter.value||groupedKinds.value[0]||'PURCHASE_RECEIPT';if(route.query.sourceId&&sourceOptions.value.some(p=>Number(p.id)===Number(route.query.sourceId)))form.source_id=Number(route.query.sourceId);docLines.value=[{material_id:'',lot_id:'',lot_no:'',location_id:'',quantity:1}]}
  if(kind==='disposition')form.decision='REWORK'
  if(kind==='notice')form.kind='info'
  if(kind==='inspect'){form.template_id='';form.qualified_quantity=row?.quantity;form.results={}}
}
const inspectionItems=computed(()=>lookup['qc-lines']?.filter(r=>Number(r.template_id)===Number(form.template_id)).map(l=>lookup['qc-items']?.find(i=>i.id===l.item_id)).filter(Boolean) as Row[]||[])
function result(id:any){if(!form.results[id])form.results[id]={actual:'',result:'PASS'};return form.results[id]}
async function save(){await run(async()=>{
  switch(modal.value){
    case 'report':await request.post('/mes/reports',form);break
    case 'dispatch':await request.post(`/mes/tasks/${form.id}/dispatch`,form);break
    case 'disposition':await request.post(`/mes/nonconformities/${form.id}/disposition`,form);break
    case 'rework':await request.post(`/mes/reworks/${selected.value?.rework_id}/complete`,form);break
    case 'notice':await request.post('/mes/notices',form);await auth.loadNotifications();break
    case 'document':{const data={...form,lines:docLines.value.map(l=>({...l,location_id:l.location_id||null,lot_id:l.lot_id||null,unit_id:l.unit_id||null}))};if(form.id)await request.put(`/mes/documents/${form.id}`,data);else await request.post('/mes/documents',data);break}
    case 'inspect':await request.post(`/mes/document-lines/${form.id}/inspect`,form);break
    case 'package':{const id=await request.post<number>('/mes/packages',{...form,customer_id:form.customer_id||null,order_id:form.order_id||null});await showQr(id);break}
    case 'item':await request.post(`/mes/packages/${form.id}/items`,form);break
    case 'child':await request.post(`/mes/packages/${form.id}/children`,form);break
    case 'split':await request.post(`/mes/tasks/${form.id}/split`,form);break
    case 'work':{const w=await request.post<Row>('/mes/work-orders',{...form,order_id:form.order_id||null});if(dedicatedKind.value==='LINE_ISSUE')createdWork.value=Number(w.id);if(props.formOnly)emit('created',Number(w.id));break}
    case 'decompose':await request.post(`/mes/work-orders/${form.id}/decompose`,form);break
  }completeDrafts();modal.value=''
})}
async function editDocument(row:Row){try{open('document',row);Object.assign(form,row);const lines=await request.get<Row[]>(`/mes/documents/${row.id}/lines`);docLines.value=lines.map(l=>({...l,unit_id:l.input_unit_id||'',quantity:l.entered_quantity||l.quantity}));form.business_date=String(row.business_date||'').slice(0,10)}catch(e:any){error.value=e.message;modal.value=''}}
async function rejectReport(row:Row){const reason=window.prompt('请填写驳回原因');if(reason?.trim())await run(()=>request.post(`/mes/reports/${row.id}/reject`,{reason}))}
async function revokeSession(row:Row){if(window.confirm(`确认退出 ${row.name} 的此在线会话？该用户需要重新登录。`))await run(()=>request.post(`/mes/sessions/${row.session_id}/revoke`))}
async function show(row:Row){selected.value=row;if(tab.value==='documents')detail.value=await request.get<Row[]>(`/mes/documents/${row.id}/lines`);if(tab.value==='packages')detail.value=await request.get<Row[]>(`/mes/packages/${row.id}/contents`);if(tab.value==='line-stock')detail.value=await request.get<Row[]>(`/mes/line-movements/${row.work_order_id}`)}
async function showSop(row:Row){images.value.forEach(URL.revokeObjectURL);images.value=[];try{const sops=await request.get<Row[]>(`/mes/task-sops/${row.id}`);for(const sop of sops){const response=await fetch(sop.image_path,{headers:{Authorization:`Bearer ${auth.currentUser?.token}`}});if(!response.ok)throw new Error('SOP图片读取失败');images.value.push(URL.createObjectURL(await response.blob()))}if(!sops.length)message.value='该工序尚未配置启用的SOP'}catch(e:any){error.value=e.message}}
async function barcode(){try{const data=await request.get<Row>('/mes/barcode',{params:{kind:form.barcode_kind||'MATERIAL',id:form.barcode_id}});qrContent.value=data.content;qrImage.value=await QRCode.toDataURL(data.content,{width:280,margin:4,errorCorrectionLevel:'M'});barcodeImage.value=/^[\x20-\x7e]{1,100}$/.test(data.content)?barcodeSvg(data.content):''}catch(e:any){error.value=e.message}}
async function showQr(id:number){try{const data=await request.get<Row>('/mes/barcode',{params:{kind:'PACKAGE',id}});qrContent.value=data.content;qrImage.value=await QRCode.toDataURL(data.content,{width:280,margin:4,errorCorrectionLevel:'M'})}catch(e:any){error.value=e.message}}
function resetContext(kind=false){if(kind){form.source_id='';form.name=(docKinds[form.kind]||'仓储')+'单';}lookup.workMaterials=[];lookup.returnLots=[];docLines.value=[{material_id:'',unit_id:'',lot_id:'',lot_no:'',location_id:'',quantity:1}]}
function materialChanged(line:Row){
 line.lot_id='';line.unit_id='';line.location_id=''
 if(['LINE_ISSUE','SALES_SHIPMENT'].includes(form.kind)){
  if(!lotOptions(line).length&&!docLines.value.some(other=>other!==line&&other.material_id)){
   const warehouse=stockedWarehouses(line)[0];if(warehouse){form.warehouse_id=warehouse.id;warehouseChanged()}
  }
  const lots=lotOptions(line);if(lots.length===1){line.lot_id=lots[0].lot_id;chooseLot(line)}
 }
}
function warehouseChanged(){for(const line of docLines.value){line.location_id='';if(isStockOut.value)line.lot_id=''}}
function chooseLot(line:Row){const stock=(lookup.stock||[]).filter(s=>Number(s.warehouse_id)===Number(form.warehouse_id)&&Number(s.material_id)===Number(line.material_id)&&Number(s.lot_id)===Number(line.lot_id)&&Number(s.quantity)>0);const locations=[...new Set(stock.map(s=>s.location_id))];if(isStockOut.value)line.location_id=locations.length===1?(locations[0]||''):'';else line.location_id=lookup.locations?.find(l=>Number(l.warehouse_id)===Number(form.warehouse_id))?.id||''}
async function fillWorkMaterials(){if(!form.source_id)return;const uses=(lookup.workMaterials||[]).filter(m=>Number(m.unissued_quantity)>0);if(!uses.length){error.value='该工单没有待领物料，请检查BOM或已领料记录';return}const lines:Row[]=[];for(const m of uses){let remaining=Number(m.unissued_quantity);for(const stock of (lookup.stock||[]).filter(i=>Number(i.warehouse_id)===Number(form.warehouse_id)&&Number(i.material_id)===Number(m.material_id)&&Number(i.quantity)>0)){if(remaining<=0)break;const take=Math.min(remaining,Number(stock.quantity));lines.push({material_id:m.material_id,quantity:take,unit_id:'',lot_id:stock.lot_id,location_id:stock.location_id||''});remaining-=take}if(remaining>0)lines.push({material_id:m.material_id,quantity:remaining,unit_id:'',lot_id:'',location_id:''})}docLines.value=lines;error.value=lines.some(l=>!l.lot_id)?'部分物料库存不足或缺少批次，请补充采购入库或更换仓库后再保存':''}
function applyRoute(){documentFilter.value='';modal.value='';qrImage.value='';qrContent.value='';const requested=String(props.initialTab||route.meta.mesTab||route.query.tab||'');const next=tabs.value.some(t=>t[0]===requested)?requested:tabs.value[0]?.[0]||'calendar';if(tab.value===next)load();else tab.value=next}
watch(modal,(value,old)=>{if(props.formOnly&&old&&!value)emit('close')})
watch(tab,()=>{if(ready.value)load()})
watch(()=>route.fullPath,()=>{if(ready.value)applyRoute()})
watch(()=>form.product_id,()=>{if(modal.value==='work'){form.bom_id=lookup['bom-versions']?.find(b=>Number(b.product_id)===Number(form.product_id))?.id||'';form.route_id=lookup.routes?.find(r=>Number(r.product_id)===Number(form.product_id))?.id||''}})
let sourceRequest=0
watch(()=>[form.kind,form.source_id],async()=>{const revision=++sourceRequest;if(modal.value!=='document'||!form.source_id)return;try{if(['PURCHASE_RETURN','SALES_RETURN'].includes(form.kind)){const lots=await request.get<Row[]>('/mes/return-lots',{params:{kind:form.kind,source:form.source_id}});if(revision===sourceRequest)lookup.returnLots=lots.map(l=>({...l,returned_quantity:Number(l.received_quantity)-Number(l.quantity)}))}if(['LINE_ISSUE','LINE_RETURN'].includes(form.kind)){const materials=await request.get<Row[]>(`/fulfillment/work-orders/${form.source_id}/materials`);if(revision===sourceRequest)lookup.workMaterials=materials}}catch(e:any){if(revision===sourceRequest){lookup.returnLots=[];error.value=e.message}}})
onMounted(async()=>{try{await auth.refreshSettings();await lookups();ready.value=true;applyRoute();if(props.formOnly)open('work');await auth.loadNotifications()}catch(e:any){error.value=e.message}})
onBeforeUnmount(()=>images.value.forEach(URL.revokeObjectURL))

const completeDrafts=useFormDrafts({modal:{open:modal,fields:{form,docLines}, record:()=>(form as Record<string,any>).id || selected.value?.id}})
</script>

<template><component :is="embedded ? 'div' : MainLayout" :full-width="purchaseDocuments" :class="{'work-form-only':formOnly}">
  <PurchaseNavigation v-if="!embedded && ['/purchase/receipts','/purchase/returns'].includes(route.path)" group="receipts" />
  <div class="mes-hero-label">MANUFACTURING OPERATIONS</div><div class="module-heading"><div class="module-heading-mark" aria-hidden="true">MES</div><div><h1 class="text-2xl font-bold mb-1">{{pageTitle}}</h1><p class="text-gray-500">{{pageDescription}}</p></div></div>
  <div v-if="!dedicated" class="mes-module-tabs" role="tablist" aria-label="运营功能"><button v-for="t in tabs" role="tab" :aria-selected="tab===t[0]" :key="t[0]" class="px-3 py-2 rounded-lg border" :class="tab===t[0]?'bg-blue-600 text-white':'bg-white'" @click="tab=t[0]">{{t[1]}}</button></div>
  <div v-if="route.path==='/purchase/receipts' && route.query.sourceId" class="mb-4 text-sm text-blue-700">当前仅显示所选采购订单的收货记录。新建收货单时自动带入该订单（需已审批）。<router-link class="ml-3 underline" to="/purchase/receipts">查看全部收货</router-link></div>
  <p v-if="!ready&&!error" class="p-5 text-sm text-gray-500">正在加载业务资料…</p>
  <p v-if="error" role="alert" class="bg-red-50 text-red-700 p-3 rounded mb-4">{{error}}</p><p v-if="message" role="status" class="bg-green-50 text-green-700 p-3 rounded mb-4">{{message}}</p>
  <div v-if="['/inventory/in','/inventory/out'].includes(route.path)" class="mb-5 flex justify-end">
    <button v-if="can(5)&&groupedKinds.length>0" type="button" class="btn-primary" :disabled="busy||!ready" @click="open('document')">{{route.path==='/inventory/out'?'新建出库单据':'新建入库单据'}}</button>
  </div>
  <div v-else class="bg-white border rounded-xl p-4 mb-5 flex gap-3 items-center flex-wrap">
    <select v-if="Array.isArray(route.meta.documentKinds)&&route.path!=='/inventory/in'" v-model="documentFilter" @change="load" class="border rounded px-3 py-2" aria-label="按出入库业务类型筛选"><option value="">全部业务类型</option><option v-for="kind in groupedKinds" :key="kind" :value="kind">{{docKinds[kind]}}</option></select><button v-if="!purchaseDocuments" class="border rounded px-3 py-2" @click="load">刷新</button><router-link v-if="!purchaseDocuments" to="/foundation/categories" class="text-blue-600">维护基础配置 →</router-link>
    <button v-if="tab==='work-orders'&&can(1,2)" class="bg-blue-600 text-white px-3 py-2 rounded" :disabled="busy||!ready" @click="open('work')">新建生产工单</button><button v-if="tab==='documents'&&can(5)&&(!Array.isArray(route.meta.documentKinds)||groupedKinds.length>0)" class="bg-blue-600 text-white px-3 py-2 rounded" :disabled="busy||!ready" @click="open('document')">{{dedicatedKind==='PURCHASE_RECEIPT'?'新建入库单':dedicatedKind==='PURCHASE_RETURN'?'新建退货单':dedicatedKind?'新建'+docKinds[dedicatedKind]+'单':'新建仓储草稿'}}</button>
    <button v-if="tab==='packages'&&can(5)" class="bg-blue-600 text-white px-3 py-2 rounded" :disabled="busy||!ready" @click="open('package')">新建包装箱</button>
    <button v-if="tab==='notices'&&can(1,2,11)" class="bg-blue-600 text-white px-3 py-2 rounded" :disabled="busy||!ready" @click="open('notice')">发布公告</button>
    <button v-if="tab==='checks'&&can(8,11)" class="border rounded px-3 py-2" :disabled="busy" @click="run(()=>request.post('/mes/checks/generate'))">检查到期计划</button>
    <button v-if="dedicatedKind==='LINE_ISSUE'&&can(1,2)" class="border rounded px-3 py-2" :disabled="busy||!ready" @click="open('work')">先创建生产工单</button><router-link v-if="['LINE_ISSUE','LINE_RETURN'].includes(dedicatedKind)&&can(1,2,3,4,5)" to="/production/work-orders" class="text-blue-600 text-sm">查看生产工单 →</router-link><p v-if="tab==='documents' && !purchaseDocuments" class="text-sm text-gray-500">草稿 → 确认 → 逐批检验 → 执行过账；已过账单据不可编辑。</p>
  </div>
  <div v-if="tab==='barcode'" class="bg-white border rounded-xl p-5"><select v-model="form.barcode_kind" class="border p-2 rounded"><option v-for="(name,kind) in {MATERIAL:'物料产品',WAREHOUSE:'仓库',CUSTOMER:'客户',SUPPLIER:'供应商',EQUIPMENT:'设备',STATION:'工作站',PACKAGE:'包装箱',INVENTORY:'物资库存'}" :key="kind" :value="kind">{{name}}</option></select><input v-model="form.barcode_id" type="number" min="1" placeholder="档案编号" class="border rounded p-2 mx-3" /><button class="bg-blue-600 text-white px-4 py-2 rounded" @click="barcode">生成条码</button><div v-if="barcodeImage" class="mt-6"><img :src="barcodeImage" alt="可扫描生产要素条码" class="max-w-full" /><a :href="barcodeImage" download="MES-barcode.svg" class="text-blue-600">下载条码</a></div></div>
  <ProductionGantt v-if="tab==='planning'" :rows="rows" :work-orders="lookup.workOrders || []" />
  <section v-if="tab==='calendar'" class="bg-white border rounded-xl p-5 mb-5"><div class="flex items-center gap-4 mb-4"><h2 class="font-semibold">班组与人员月历</h2><input v-model="calendarMonth" type="month" aria-label="排班月份" class="border rounded p-2" /></div><div class="grid grid-cols-7"><div v-for="name in ['周一','周二','周三','周四','周五','周六','周日']" :key="name" class="bg-slate-50 p-3 text-center text-sm">{{name}}</div><div v-for="day in calendarDays" :key="day.key" class="border p-2 min-h-28" :class="day.current?'bg-white':'bg-gray-50 text-gray-400'"><span class="text-sm">{{day.day}}</span><div v-for="(event,index) in day.events" :key="index" class="bg-blue-50 rounded text-blue-800 text-xs p-2 mt-1 break-words">{{event.team_name}} · {{event.real_name||''}}<br/>{{event.station_name}}<br/>{{String(event.start_at).slice(11,16)}}—{{String(event.end_at).slice(11,16)}}</div></div></div></section>
  <div v-if="dedicatedKind==='LINE_RETURN'" class="bg-blue-50 text-blue-700 border border-blue-100 rounded-xl p-4 text-sm mb-4">退料单必须关联已有领料记录且线边有余料的工单；新工单没有领料时，不能直接退料。</div>
  <p v-if="dedicated&&ready&&!rows.length&&!error" class="text-sm text-gray-500 p-5 bg-white rounded-xl border mb-4">暂无{{pageTitle}}记录，可通过上方按钮开始创建。仓储单据由仓管员执行，生产工单由生产主管下达。</p>
  <QueryTable v-if="tab!=='barcode'" :rows="fittedDocuments ? pageRows : tableRows" :columns="warehouseDocuments ? warehouseColumns : purchaseDocuments ? purchaseColumns : visibleCols" class="mes-record-table" :class="{'warehouse-document-table':warehouseDocuments}" :fit="fittedDocuments">
    <template v-if="fittedDocuments" #heading>操作</template>
    <template v-if="fittedDocuments" #default="{ row: r }"><div class="flex flex-wrap items-center justify-center gap-2"><button type="button" class="document-view-button" @click="viewDocument(r)">查看</button><button v-if="r.status==='DRAFT'&&can(5)" class="text-blue-600" @click="editDocument(r)">编辑头部与明细</button><button v-if="r.status==='DRAFT'&&can(5)" class="text-blue-600" :disabled="busy" @click="run(()=>request.post(`/mes/documents/${r.id}/confirm`))">确认</button><button v-if="r.status==='CONFIRMED'&&can(5)" class="text-blue-600" :disabled="busy" @click="run(()=>request.post(`/mes/documents/${r.id}/post`))">执行过账</button><button v-if="['DRAFT','CONFIRMED'].includes(r.status)&&can(5)" class="text-red-600" :disabled="busy" @click="run(()=>request.post(`/mes/documents/${r.id}/cancel`))">取消</button></div></template>
  </QueryTable>
  <TablePagination v-if="fittedDocuments" v-model:page="page" v-model:page-size="pageSize" :total="total" :label="pageTitle" />
  <div v-if="qrImage" class="bg-white rounded-xl border p-5 my-5"><h2 class="font-semibold">生产要素二维码</h2><img :src="qrImage" alt="可扫描的生产要素二维码" width="280" height="280"/><p>{{qrContent}}</p><a :href="qrImage" download="MES-qrcode.png" class="text-blue-600">下载二维码</a></div>
  <div v-if="!fittedDocuments&&rows.length&&['work-orders','planning','reports','rotations','nonconformities','documents','packages','line-stock','jobs','sessions'].includes(tab)" class="bg-white border rounded-xl mt-5 divide-y"><div v-for="r in (purchaseDocuments ? pageRows : rows)" :key="r.id" class="p-3 flex flex-wrap items-center gap-3"><span class="mr-auto font-medium">{{r.task_no||r.code||r.inspection_code||r.work_order_code||r.id}}</span>
    <template v-if="tab==='work-orders'&&can(1,2)"><button class="text-blue-600" :disabled="busy||!ready" @click="open('decompose',r)">分解半成品子工单</button><router-link :to="`/manufacturing?workOrder=${r.id}`" class="text-blue-600">工序执行 →</router-link></template><template v-if="tab==='planning'"><button v-if="can(1,2)&&r.task_status<=1" class="text-blue-600" :disabled="busy||!ready" @click="open('split',r)">拆分到多工作站</button><button v-if="can(1,2)&&r.task_status<=2" class="text-blue-600" :disabled="busy||!ready" @click="open('dispatch',r)">分派/调整时间</button><button class="text-blue-600" @click="showSop(r)">查看工序SOP</button><router-link :to="`/manufacturing?workOrder=${r.work_order_id}&taskId=${r.id}`" class="text-blue-600">开工/报工/检验 →</router-link></template>
    <button v-if="tab==='rotations'&&can(1,2)" class="text-blue-600" :disabled="busy" @click="run(()=>request.post(`/mes/rotations/${r.id}/generate`))">生成轮班日历</button>
    <template v-if="tab==='nonconformities'"><button v-if="r.status==='SCRAP_PENDING'&&can(5)" class="text-red-600" :disabled="busy" @click="run(()=>request.post(`/mes/nonconformities/${r.id}/scrap`))">执行整批报废</button><button v-if="r.status==='OPEN'&&can(4)" class="text-blue-600" :disabled="busy||!ready" @click="open('disposition',r)">审批处置</button><button v-if="r.rework_status==='PENDING'&&can(3)" class="text-blue-600" :disabled="busy||!ready" @click="open('rework',r)">提交返工结果</button></template>
    <template v-if="tab==='reports'&&r.status==='PENDING'&&can(1,2)"><button class="text-blue-600" :disabled="busy" @click="run(()=>request.post(`/mes/reports/${r.id}/confirm`))">确认报工并扣料</button><button class="text-red-600" @click="rejectReport(r)">驳回</button></template>
    <template v-if="tab==='documents'"><button v-if="r.status==='DRAFT'&&can(5)" class="text-blue-600" @click="editDocument(r)">编辑头部与明细</button><button v-if="r.status==='DRAFT'&&can(5)" class="text-blue-600" :disabled="busy" @click="run(()=>request.post(`/mes/documents/${r.id}/confirm`))">确认</button><button v-if="r.status==='CONFIRMED'&&can(5)" class="text-blue-600" :disabled="busy" @click="run(()=>request.post(`/mes/documents/${r.id}/post`))">执行过账</button><button v-if="['DRAFT','CONFIRMED'].includes(r.status)&&can(5)" class="text-red-600" :disabled="busy" @click="run(()=>request.post(`/mes/documents/${r.id}/cancel`))">取消</button></template>
    <template v-if="tab==='packages'"><button class="text-blue-600" @click="showQr(r.id)">包装箱二维码</button><button class="text-blue-600" @click="show(r)">追溯箱内物料</button><template v-if="r.status==='DRAFT'&&can(5)"><button class="text-blue-600" :disabled="busy||!ready" @click="open('item',r)">装入物料</button><button class="text-blue-600" :disabled="busy||!ready" @click="open('child',r)">装入子箱</button><button class="text-blue-600" :disabled="busy" @click="run(()=>request.post(`/mes/packages/${r.id}/confirm`))">确认装箱</button></template></template>
    <template v-if="tab==='jobs'"><router-link to="/foundation/jobs" class="text-blue-600">配置启用与间隔</router-link><button v-if="r.enabled" class="text-blue-600" :disabled="busy" @click="run(()=>request.post(`/mes/jobs/${r.code}/run`))">立即执行</button></template>
    <button v-if="tab==='sessions'" class="text-red-600" @click="revokeSession(r)">让此会话重新登录</button>
    <button v-if="tab==='line-stock'" class="text-blue-600" @click="show(r)">线边流水</button>
  </div></div>
  <div v-if="documentDetailOpen && fittedDocuments" class="modal-mask fixed inset-0 bg-black/40 z-[80] flex items-center justify-center p-5" role="dialog" aria-modal="true" aria-label="单据详情" @keydown.esc="documentDetailOpen=false">
    <section class="modal-card bg-white rounded-xl p-6 max-w-6xl w-full max-h-[90vh] overflow-auto">
      <div class="flex items-center justify-between gap-4 mb-5"><h2 class="text-xl font-semibold">{{selected?.kind==='PURCHASE_RETURN'?'退货单详情':['LINE_ISSUE','SALES_SHIPMENT'].includes(selected?.kind)?'出库单详情':'入库单详情'}} · {{selected?.code}}</h2><button type="button" aria-label="关闭单据详情" @click="documentDetailOpen=false">关闭</button></div>
      <dl class="grid grid-cols-2 md:grid-cols-3 gap-4 mb-5 text-sm">
        <div><dt class="text-gray-500">名称</dt><dd>{{selected?.name||'—'}}</dd></div>
        <div><dt class="text-gray-500">来源编号</dt><dd>{{selected?.source_id||'—'}}</dd></div>
        <div><dt class="text-gray-500">仓库</dt><dd>{{selected?.warehouse_name||'—'}}</dd></div>
        <div><dt class="text-gray-500">经办人</dt><dd>{{selected?.actor_name||'—'}}</dd></div>
        <div><dt class="text-gray-500">业务日期</dt><dd>{{selected?.business_date||'—'}}</dd></div>
        <div><dt class="text-gray-500">原因</dt><dd>{{selected?.reason||'—'}}</dd></div>
      </dl>
      <p v-if="documentDetailBusy" role="status">正在加载明细…</p>
      <p v-else-if="documentDetailError" role="alert" class="text-red-600">{{documentDetailError}} <button class="text-blue-600" @click="viewDocument(selected!)">重试</button></p>
      <QueryTable v-else :rows="detail" :columns="detail.length ? Object.keys(detail[0]).filter(k=>names[k]).map(k=>({key:k,label:names[k]})) : []" />
    </section>
  </div>
  <section v-if="detail.length && !fittedDocuments" class="bg-white border rounded-xl mt-5 p-5"><h2 class="font-semibold mb-4">{{selected?.code||selected?.work_order_code}} 明细</h2><QueryTable :rows="detail" :columns="Object.keys(detail[0]).filter(k=>names[k]).map(k=>({key:k,label:names[k]}))" /><div v-if="tab==='documents'&&can(4)" class="flex gap-3 mt-4"><button v-for="r in detail" :key="r.id" class="text-blue-600" :disabled="busy||!ready" @click="open('inspect',r)">检验 {{r.material_name}} · {{r.lot_no}}</button></div></section>
  <div v-for="src in images" :key="src" class="bg-white rounded-xl border mt-5 p-5"><img :src="src" alt="当前工序SOP" class="max-w-full" /></div>
  <div v-if="modal" role="dialog" aria-modal="true" aria-label="业务单据" class="modal-mask fixed inset-0 bg-black/40 z-[80] flex items-center justify-center p-5"><form class="modal-card bg-white rounded-xl p-6 max-w-4xl w-full max-h-[90vh] overflow-auto space-y-4" @submit.prevent="save"><p class="text-xs text-gray-500 mb-3" role="note">退出填写会保留草稿；保存成功后自动关闭。</p><h2 class="text-xl font-semibold">{{({dispatch:'生产任务排产',disposition:'不合格处置审批',rework:'返工结果',notice:'发布公告',document:docKinds[form.kind]?docKinds[form.kind]+'单':'仓储单据草稿',inspect:'物料批次检验',package:'新建包装箱',item:'装入库存物料',child:'关联已确认子箱',split:'拆分工序任务',work:'新建备货或订单工单',decompose:'分解半成品子工单'} as Row)[modal]}}</h2><p v-if="error" class="text-red-600">{{error}}</p>
    <template v-if="modal==='report'"><label class="block">生产任务<select v-model="form.task_id" required class="border rounded p-2 w-full"><option value="">请选择</option><option v-for="t in lookup.planning?.filter(t=>[1,2].includes(Number(t.task_status))&&(role!==3||Number(t.assigned_user_id)===Number(auth.currentUser?.id)))" :key="t.id" :value="t.id">{{t.task_no}} · {{t.operation_name}} · {{t.assigned_user_name}} · 计划{{t.quantity}}</option></select></label><label v-if="can(1,2)" class="block">实际报工人<select v-model="form.reporter_id" required class="border rounded p-2 w-full"><option v-for="p in lookup.people?.filter(p=>p.roleId===3)" :key="p.id" :value="p.id">{{p.realName}}</option></select></label><label class="block">合格品数量<input v-model="form.good_quantity" type="number" min="0" step="1" required class="border rounded p-2 w-full" /></label><label class="block">不良品数量<input v-model="form.bad_quantity" type="number" min="0" step="1" required class="border rounded p-2 w-full" /></label><label class="block">实际报工时间<input v-model="form.report_time" type="datetime-local" required class="border rounded p-2 w-full" /></label><textarea v-model="form.remark" maxlength="500" placeholder="生产情况与不良现象" class="border rounded p-2 w-full" /><p class="text-sm text-gray-500">主管确认后才扣减线边耗料；含不良品的批次须经过处置与复检。</p></template>
    <template v-if="modal==='work'"><label class="block">生产产品<select aria-label="生产产品" v-model="form.product_id" required class="border rounded p-2 w-full"><option value="">选择生产产品</option><option v-for="p in lookup.products" :key="p.id" :value="p.id" :disabled="!producibleProducts.some(product=>product.id===p.id)">{{p.product_name}}{{producibleProducts.some(product=>product.id===p.id)?'':'（请先配置BOM及工艺）'}}</option></select></label><p v-if="!producibleProducts.length" class="text-amber-700 text-sm">暂无配置完整BOM与工艺路线的产品，请先在基础配置中心维护后创建工单。</p><label class="block">关联订单（留空为库存备货）<select v-model="form.order_id" class="border rounded p-2 w-full"><option value="">库存备货</option><option v-for="o in lookup.orders" :key="o.id" :value="o.id">{{sourceName(o)}}</option></select></label><label class="block">生产数量<input v-model="form.quantity" type="number" min="1" step="1" required placeholder="生产数量" class="border rounded p-2 w-full" /></label><label class="block">BOM版本<select v-model="form.bom_id" required class="border rounded p-2 w-full"><option value="">选择BOM版本</option><option v-for="b in lookup['bom-versions']?.filter(b=>Number(b.product_id)===Number(form.product_id))" :key="b.id" :value="b.id">{{b.name}} · {{b.version}}</option></select></label><label class="block">工艺路线<select v-model="form.route_id" required class="border rounded p-2 w-full"><option value="">选择工艺路线</option><option v-for="r in lookup.routes?.filter(r=>Number(r.product_id)===Number(form.product_id))" :key="r.id" :value="r.id">{{r.name}} · {{r.version}}</option></select></label></template>
    <label v-if="['work','decompose'].includes(modal)" class="block">默认负责人<select v-model="form.owner_id" required class="border rounded p-2 w-full"><option v-for="p in lookup.people?.filter(p=>p.roleId===3)" :key="p.id" :value="p.id">{{p.realName}}</option></select></label>
    <p v-if="modal==='decompose'" class="text-sm text-gray-600">在领料前分解；系统将按已配置的半成品产品、BOM和路线递归建立子工单。半成品完成并入库后，由父工单领用。</p>
    <label v-if="modal==='split'" class="block">拆出数量<input v-model="form.quantity" type="number" min="1" :max="Number(selected?.quantity)-1" step="1" required class="border rounded p-2 w-full" /><span class="text-sm text-gray-500">拆分后请分别给两条任务分派工作站和负责人；总量保持不变。</span></label>
    <template v-if="modal==='dispatch'"><label class="block">工作站<select v-model="form.station_id" required class="border rounded p-2 w-full"><option v-for="s in lookup.stations" :key="s.id" :value="s.id">{{s.name}}</option></select></label><label class="block">操作工<select v-model="form.owner_id" required class="border rounded p-2 w-full"><option v-for="p in lookup.people?.filter(p=>p.roleId===3)" :key="p.id" :value="p.id">{{p.realName}}</option></select></label><label class="block">开始时间<input v-model="form.start_at" type="datetime-local" required class="border rounded p-2 w-full" data-date-role="start" data-date-pair="_at"></label><label class="block">结束时间<input v-model="form.end_at" type="datetime-local" required class="border rounded p-2 w-full" data-date-role="end" data-date-pair="_at"></label><p class="text-sm text-gray-500">时间必须被所选工作站的人员排班覆盖，且不能与其他任务冲突。</p></template>
    <template v-if="modal==='disposition'"><label class="block">处置方式<select v-model="form.decision" class="border rounded p-2 w-full"><option value="REWORK">返工后复检</option><option value="REJECT">拒收</option><option value="SCRAP">报废并冻结工单</option></select></label><label class="block">缺陷分类<select v-model="form.defect_id" class="border rounded p-2 w-full"><option value="">请选择</option><option v-for="d in lookup.defects" :key="d.id" :value="d.id">{{d.name}} · {{d.severity}}</option></select></label><textarea v-model="form.reason" required maxlength="500" placeholder="填写处置依据" class="border rounded p-2 w-full" /></template>
    <textarea v-if="modal==='rework'" v-model="form.result" required maxlength="500" placeholder="填写实际返工内容，完成后仍须由质检员复检" class="border rounded p-2 w-full" />
    <template v-if="modal==='notice'"><input v-model="form.title" required maxlength="200" placeholder="公告标题" class="border rounded p-2 w-full" /><textarea v-model="form.content" required maxlength="10000" placeholder="公告内容" class="border rounded p-2 w-full" /><label class="block">接收岗位（留空为全员）<select v-model="form.target_role" class="border rounded p-2 w-full"><option value="">全员</option><option v-for="r in lookup.roles" :key="r.id" :value="r.id">{{r.name}}</option></select></label><label class="block">失效时间（可选）<input v-model="form.expires_at" type="datetime-local" class="border rounded p-2 w-full" /></label></template>
    <template v-if="modal==='document'">
      <div class="grid grid-cols-2 gap-4"><label class="block">单据名称<input v-model="form.name" required maxlength="100" class="border rounded p-2 w-full" /></label><label class="block">业务日期<input v-model="form.business_date" type="date" required class="border rounded p-2 w-full" /></label></div>
      <label class="block">单据类型<select v-model="form.kind" :disabled="Boolean(dedicatedKind)||Boolean(form.id)" @change="resetContext(true)" required class="border rounded p-2 w-full"><option v-for="(name,kind) in (Array.isArray(route.meta.documentKinds)?Object.fromEntries(groupedKinds.map(k=>[k,docKinds[k]])):docKinds)" :key="kind" :value="kind">{{name}}</option></select></label>
      <label v-if="form.kind==='PURCHASE_RETURN'" class="block">供应商<select v-model="form.supplier_id" required @change="resetContext(true)" class="border rounded p-2 w-full"><option value="">请选择供应商</option><option v-for="s in lookup.suppliers" :key="s.id" :value="s.id">{{s.supplier_name}}</option></select></label><p v-if="['LINE_RETURN','PRODUCTION_RECEIPT'].includes(form.kind)&&!sourceOptions.length" class="text-sm text-amber-700">{{form.kind==='PRODUCTION_RECEIPT'?'暂无已完工放行且有剩余产出的工单，请先完成生产报工与质检；已全部入库的工单不会重复显示。':'暂无有余料可退的工单，请确认已领料且仍有原材料结余。'}}</p><label class="block">{{sourceLabel}}<select v-model="form.source_id" @change="resetContext()" required class="border rounded p-2 w-full" data-testid="document-source"><option value="">请选择{{sourceLabel}}</option><option v-for="item in sourceOptions" :key="item.id" :value="item.id">{{sourceName(item)}}</option></select></label>
      <p v-if="!sourceOptions.length" class="text-amber-700 text-sm">{{form.kind==='LINE_ISSUE'?'没有可领料的生产工单，请先创建生产工单。':form.kind==='LINE_RETURN'?'没有线边余料可退的工单，请先完成生产领料。':'当前没有符合状态要求的来源单据，请先完成前序业务。'}}</p>
      <label class="block">{{isStockOut?'出库仓库':'入库仓库'}}<select v-model="form.warehouse_id" @change="warehouseChanged" required class="border rounded p-2 w-full" data-testid="document-warehouse"><option value="">请选择仓库</option><option v-for="w in availableWarehouses" :key="w.id" :value="w.id">{{w.warehouse_name}}</option></select></label>
      <label class="block">原因／备注<textarea v-model="form.reason" :required="form.kind?.endsWith('RETURN')" maxlength="500" placeholder="退料或退货须填写原因" class="border rounded p-2 w-full" /></label>
      <button v-if="form.kind==='LINE_ISSUE'" type="button" :disabled="!form.source_id||!form.warehouse_id" class="text-blue-600 border rounded p-2 disabled:opacity-40" @click="fillWorkMaterials">按工单BOM带出待领物料与批次</button>
      <div v-for="(line,index) in docLines" :key="index" data-testid="document-line" class="border rounded-xl p-4 space-y-3"><div class="flex justify-between text-sm"><strong>物料明细 {{index+1}}</strong><button v-if="docLines.length>1" type="button" class="text-red-600" @click="docLines.splice(index,1)">移除此行</button></div><div class="grid grid-cols-2 gap-4">
        <p v-if="!form.source_id" class="text-sm text-amber-700">请先选择上方来源单据／生产工单，再选择物料和批次。</p><p v-else-if="!materialOptions.length" class="text-sm text-amber-700">{{isStockOut?'当前来源没有可出库的物料批次。生产领料需有未领需求及实际库存；销售发货需有该订单已完工入库的成品。':'该来源没有可用物料。产成品入库需工单已完工放行且仍有待入库产出；生产退料需仍有未消耗的原材料。'}}</p><label>物料<select :disabled="!form.source_id || !materialOptions.length" v-model="line.material_id" @change="materialChanged(line)" required class="border rounded p-2 w-full" data-testid="line-material"><option value="">{{!form.source_id?'请先选择上方来源单据／生产工单':materialOptions.length?'请选择物料':'该来源暂无可用物料'}}</option><option v-for="m in materialOptions" :key="m.id" :value="m.id">{{m.material_name}}</option></select></label>
        <label>计量单位<select v-model="line.unit_id" class="border rounded p-2 w-full"><option value="">物料基本单位</option><option v-for="u in lookup.units" :key="u.id" :value="u.id">{{u.uom_name}}</option></select></label>
        <label>数量<input v-model="line.quantity" type="number" min="0.01" step="0.01" required class="border rounded p-2 w-full" data-testid="line-quantity" /></label>
        <label v-if="form.kind==='PURCHASE_RECEIPT'">供应商批次号<input v-model="line.lot_no" required placeholder="录入本次实际到货批次" class="border rounded p-2 w-full" /></label>
        <label v-else>物料批次<select v-model="line.lot_id" @change="chooseLot(line)" required class="border rounded p-2 w-full" data-testid="line-lot"><option value="">选择可用批次</option><option v-for="stock in lotOptions(line)" :key="stock.lot_id" :value="stock.lot_id">{{stock.lot_no}} · 可用{{stock.quantity}}{{stock.received_quantity!=null?`／原收${stock.received_quantity}／已退${stock.returned_quantity}`:''}}</option></select></label>
        <label>实际{{isStockOut?'出库':'入库'}}库位<select v-model="line.location_id" class="border rounded p-2 w-full" data-testid="line-location"><option value="">未指定库位</option><option v-for="location in lookup.locations?.filter(location=>Number(location.warehouse_id)===Number(form.warehouse_id))" :key="location.id" :value="location.id">{{location.location_name}}</option></select></label>
      </div><p v-if="line.material_id&&!lotOptions(line).length&&form.kind!=='PURCHASE_RECEIPT'" class="text-amber-700 text-sm"><template v-if="isStockOut&&stockedWarehouses(line).length">当前仓库没有该物料的可用批次，有库存的仓库：{{stockedWarehouses(line).map(w=>w.warehouse_name).join('、')}}。请在上方切换出库仓库。</template><template v-else>当前来源没有可用批次，请先核对实际库存；销售发货仅可使用该订单已完工入库的成品批次。</template></p></div>
      <button type="button" class="text-blue-600" @click="docLines.push({material_id:'',unit_id:'',lot_id:'',lot_no:'',location_id:'',quantity:1})">＋ 添加物料／批次</button>
    </template>
    <template v-if="modal==='inspect'"><select v-model="form.template_id" required class="border rounded p-2 w-full"><option value="">选择来料/出货模板</option><option v-for="t in lookup['qc-templates']?.filter(t=>t.kind!=='PROCESS')" :key="t.id" :value="t.id">{{t.name}}</option></select><label class="block">合格数量<input v-model="form.qualified_quantity" type="number" min="0" step="0.01" required class="border rounded p-2 w-full" /></label><div v-for="i in inspectionItems" :key="i.id" class="border rounded p-3"><p>{{i.name}} · {{i.standard}}</p><input v-model="result(i.id).actual" required placeholder="实测值或现象" class="border rounded p-2" /><select v-model="result(i.id).result" class="border rounded p-2"><option value="PASS">合格</option><option value="FAIL">不合格</option></select></div></template>
    <template v-if="modal==='package'"><label class="block">客户<select v-model="form.customer_id" @change="form.order_id=''" class="border rounded p-2 w-full"><option value="">不指定客户</option><option v-for="customer in lookup.customers" :key="customer.id" :value="customer.id">{{customer.customer_name}}</option></select></label><label class="block">关联销售订单（可选）<select v-model="form.order_id" class="border rounded p-2 w-full"><option value="">不关联订单</option><option v-for="order in packageOrders" :key="order.id" :value="order.id">{{sourceName(order)}}</option></select></label><div class="grid grid-cols-2 gap-3"><label v-for="(name,key) in {length_mm:'长mm',width_mm:'宽mm',height_mm:'高mm',net_weight:'净重kg',gross_weight:'毛重kg'}" :key="key">{{name}}<input v-model="form[key]" type="number" min="0.01" step="0.01" required class="border rounded p-2 w-full" /></label></div><p class="text-sm text-gray-500">保存后可装入已入库的半成品或成品，也可将已确认的内箱装入外箱。</p></template>
    <template v-if="modal==='item'"><label class="block">可装箱库存<select v-model="form.inventory_id" required class="border rounded p-2 w-full" data-testid="package-stock"><option value="">请选择成品或半成品库存</option><option v-for="stock in packageStock" :key="stock.id" :value="stock.id">{{stock.material_name}} · {{stock.lot_no}} · {{stock.warehouse_name}} · 库存{{stock.quantity}}</option></select></label><label class="block">装箱数量<input v-model="form.quantity" type="number" min="0.01" step="0.01" required class="border rounded p-2 w-full" /></label><p v-if="!packageStock.length" class="text-amber-700 text-sm">没有可装箱的仓库库存。请先完成质检放行和产成品入库；线边在制品不能直接装箱。</p><router-link to="/inventory/product-receipts" class="text-blue-600">前往产成品入库 →</router-link></template>
    <select v-if="modal==='child'" v-model="form.child_id" required class="border rounded p-2 w-full"><option v-for="p in rows.filter(p=>p.status==='CONFIRMED'&&!p.parent_id&&p.id!==form.id)" :key="p.id" :value="p.id">{{p.code}}</option></select>
    <div class="flex justify-end gap-4"><button type="button" @click="modal=''">取消</button><button :disabled="busy" class="bg-blue-600 text-white rounded px-5 py-2">{{busy?'正在处理…':'保存并校验'}}</button></div>
  </form></div>
</component></template>

<style scoped>
.document-view-button{display:inline-flex;align-items:center;justify-content:center;min-width:60px;padding:6px 14px;border:1px solid #ded3c1;border-radius:6px;background:#f5efe4;color:#80633e;font-size:12px;font-weight:500;line-height:1.5;transition:background .15s,border-color .15s}
.document-view-button:hover{background:#ece2d1;border-color:#c8b594}
.document-view-button:focus-visible{outline:2px solid #a98a5d;outline-offset:2px}

.warehouse-document-table :deep(th),.warehouse-document-table :deep(td){white-space:normal!important;overflow-wrap:anywhere;word-break:normal}
.warehouse-document-table :deep(th:last-child){width:20%}

.mes-record-table :deep(.query-table-fit){min-width:0}
.mes-record-table.query-table-fit :deep(th),.mes-record-table.query-table-fit :deep(td){padding:14px 8px!important;text-align:center!important}
.mes-record-table.query-table-fit :deep(th:nth-child(1)){width:11%}
.mes-record-table.query-table-fit :deep(th:nth-child(2)){width:6%}
.mes-record-table.query-table-fit :deep(th:nth-child(3)){width:7%}
.mes-record-table.query-table-fit :deep(th:nth-child(4)){width:10%}
.mes-record-table.query-table-fit :deep(th:nth-child(5)),.mes-record-table.query-table-fit :deep(th:nth-child(6)){width:15%}
.mes-record-table.query-table-fit :deep(th:nth-child(7)){width:9%}
.mes-record-table.query-table-fit :deep(th:nth-child(8)){width:10%}
.mes-record-table.query-table-fit :deep(th:nth-child(9)){width:7%}
.mes-record-table.query-table-fit :deep(th:last-child){width:10%}
.work-form-only>:not([role=dialog]){display:none}
</style>
