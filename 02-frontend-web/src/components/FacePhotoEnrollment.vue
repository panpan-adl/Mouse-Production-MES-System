<script setup lang="ts">
import { ref, onBeforeUnmount } from 'vue'
import request from '@/utils/request'
const props = defineProps<{ employeeId?: number; employeeName?: string; label?: string; disabled?: boolean; accountPassword?: string }>()
const emit = defineEmits<{ saved: []; operationError: [message: string]; operationStart: [] }>()
const dialog = ref<HTMLDialogElement>()
const password = ref(''), photo = ref(''), preview = ref(''), error = ref(''), message = ref('')
const busy = ref(false)
let selection = 0
const fileInput = ref<HTMLInputElement>()
const photoSuccess = ref(false)
function resetPhoto() { selection++;photo.value='';preview.value='';error.value='';password.value='';photoSuccess.value=false;if(fileInput.value)fileInput.value.value='' }
onBeforeUnmount(() => { selection++ })
function photoError(cause:unknown) {
 const text=cause instanceof Error?cause.message:'照片录入未完成，请稍后重试'
 if(/未检测到/.test(text)) return '未检测到人脸，请更换照片。'
 if(/多张人脸/.test(text)) return '检测到多张人脸，请更换单人照片。'
 if(/画面模糊/.test(text)) return '面部不够清晰，请更换照片。'
 if(/面部光线|画面过暗/.test(text)) return '面部光线不合适，请更换照片。'
 if(/表情|闭嘴|挤眼/.test(text)) return '面部表情幅度过大，请更换照片。'
 if(/关键点|面部距离|正对镜头|侧脸|扫描区域/.test(text)) return '面部位置或角度不合适，请更换照片。'
 return text
}
async function open() {
 if(props.disabled || busy.value)return
 message.value='';error.value='';emit('operationStart')
 if(props.accountPassword !== undefined){
  if(!props.accountPassword){emit('operationError','请输入当前账号密码');return}
  busy.value=true
  try{await request.post('/account/face/verify-password',{password:props.accountPassword})}
  catch(e){emit('operationError',e instanceof Error?e.message:'密码验证失败，请稍后重试');return}
  finally{busy.value=false}
 }
 resetPhoto();dialog.value?.showModal()
}
function close() { if(busy.value)return; dialog.value?.close();resetPhoto() }
async function choose(event: Event) {
 const file=(event.target as HTMLInputElement).files?.[0]; photo.value='';preview.value='';error.value=''
 const current=++selection
 if(!file)return
 if(!['image/jpeg','image/png'].includes(file.type)||file.size>5*1024*1024){error.value='请选择不超过5MB的JPG或PNG照片';return}
 try {
  const bitmap=await createImageBitmap(file)
  if(current!==selection){bitmap.close();return}
  if(bitmap.width>10000||bitmap.height>10000){bitmap.close();throw new Error('照片尺寸过大，请缩小后上传')}
  const scale=Math.min(640/bitmap.width,480/bitmap.height,1)
  const canvas=document.createElement('canvas');canvas.width=Math.max(1,Math.round(bitmap.width*scale));canvas.height=Math.max(1,Math.round(bitmap.height*scale))
  const context=canvas.getContext('2d')!
  context.drawImage(bitmap,0,0,canvas.width,canvas.height);bitmap.close()
  const value=canvas.toDataURL('image/jpeg',0.9)
  if(value.split(',')[1].length>350000)throw new Error('照片内容过大，请选择较小照片')
  preview.value=value;photo.value=value.split(',')[1]
 }catch(e){if(current===selection)error.value=e instanceof Error?e.message:'照片读取失败，请重新选择'}
}
async function save(){
 if(busy.value)return
 error.value=''
 if(!photo.value||(!props.employeeId && !(props.accountPassword ?? password.value))){error.value='请选择照片并输入当前登录账号的密码';return}
 busy.value=true
 try {
  await request.put(props.employeeId ? `/users/${props.employeeId}/face/photo` : '/account/face/photo',{photo:photo.value,password:props.accountPassword ?? password.value})
  photoSuccess.value=true
  emit('saved')
 }catch(e){error.value=photoError(e)}finally{busy.value=false}
}
</script>
<template>
 <button type="button" class="photo-entry" :disabled="disabled || busy" @click="open">{{ label || (employeeId ? '照片录脸' : '上传照片录入或更新') }}</button>
 <p v-if="message" role="status">{{message}}</p>
 <Teleport to="body"><dialog ref="dialog" class="photo-dialog" @cancel.prevent="close">
  <h2>{{employeeId ? `为${employeeName || '该账号'}录入人脸` : '上传照片录入人脸'}}</h2>

  <label><span v-if="employeeId">请上传该员工清晰的<strong>面部特写照</strong>，确保<strong>脸部无遮挡</strong>、正对镜头、表情自然，且画面中仅有该员工一人。</span><span v-else>请上传本人清晰的<strong>面部特写照</strong>，确保<strong>脸部无遮挡</strong>、正对镜头、表情自然，且画面中仅有您一人。</span><input ref="fileInput" type="file" accept="image/jpeg,image/png" :disabled="busy" @change="choose" /></label>
  <div v-if="preview" class="photo-result" :class="{complete:photoSuccess}"><img :src="preview" alt="待录入照片预览"/><svg v-if="photoSuccess" viewBox="0 0 64 64" aria-hidden="true"><path d="M16 33l11 11 22-25"/></svg></div>
  <p v-if="photoSuccess" class="photo-complete" role="status">录入成功</p>
  <label v-if="!employeeId && accountPassword === undefined">{{employeeId ? '管理员当前密码' : '当前账号密码'}}<input v-model="password" type="password" autocomplete="current-password" :disabled="busy" /></label>
  <p v-if="error" class="photo-error" role="alert">{{error}}</p>
  <p v-if="busy && !photoSuccess" role="status">正在检查照片并保存，请稍候…</p>
  <footer v-if="photoSuccess"><button type="button" @click="close">关闭</button></footer>
  <footer v-else><button type="button" :disabled="busy" @click="close">取消</button><button type="button" :disabled="busy || !photo || (!employeeId && !(accountPassword ?? password))" @click="save">{{busy?'正在录入…':'确认录入'}}</button></footer>
 </dialog></Teleport>
</template>
<style scoped>
.photo-entry{padding:10px 18px;border:1px solid #d8d0c2;border-radius:7px;color:#766044;background:white;font-size:13px}
.photo-dialog{width:min(560px,calc(100vw - 32px));max-height:90vh;overflow:auto;border:1px solid #e5dfd4;border-radius:18px;padding:26px;margin:auto;color:#403a31;background:#fffefa}
.photo-dialog::backdrop{background:#201b1666}.photo-dialog h2{font-size:21px;font-weight:650;margin:0 0 12px}.photo-dialog p{font-size:14px;line-height:1.7;margin:12px 0}.photo-dialog label{display:grid;gap:8px;margin-top:16px}.photo-dialog input{padding:10px;border:1px solid #d8d0c2;border-radius:8px;max-width:100%}.photo-dialog img{max-width:100%;max-height:240px;object-fit:contain;margin:12px auto}.photo-error{color:#a0352d}.photo-dialog footer{display:flex;justify-content:flex-end;gap:12px;margin-top:20px}.photo-dialog button{padding:9px 14px;border:1px solid #d8d0c2;border-radius:8px}.photo-dialog footer button:last-child{background:#766044;color:white}.photo-dialog button:disabled{opacity:.5;cursor:not-allowed}

.photo-result { position:relative;display:grid;place-items:center;margin:12px 0;overflow:hidden;border-radius:12px; }
.photo-result.complete img { filter:blur(8px); }
.photo-result svg { position:absolute;width:90px;height:90px;fill:none;stroke:#2d9b6c;stroke-width:4.5;stroke-linecap:round;stroke-linejoin:round;filter:drop-shadow(0 1px 4px white); }
.photo-dialog .photo-complete { text-align:center;font-size:24px;font-weight:650;color:#285b44; }
</style>