<script setup lang="ts">
import { useFormDrafts } from '@/composables/useFormDrafts'
import request from '@/utils/request'
import FacePhotoEnrollment from '@/components/FacePhotoEnrollment.vue'
import { useAuthStore } from '@/stores/auth'
const faceAdmin = computed(() => Number(useAuthStore().currentUser?.roleId) === 9)
import MainLayout from '@/components/MainLayout.vue'
import { Plus, Search, Edit, Trash2, RotateCcw, X, Check } from 'lucide-vue-next'
import { ref, computed, onMounted } from 'vue'
import {
  getAllUsersIncludingDeleted,
  createUser,
  updateUser,
  employeeLeave,
  restoreUser,
  getUsersByRoleId,
  getUsersByDeptId,
  type User,
  type CreateUserParams,
  type UpdateUserParams
} from '@/api/user'
import { departmentApi, type Department } from '@/api/department'

const users = ref<User[]>([])
const historyUser=ref<User|null>(null),employeeHistory=ref<Record<string,any>[]>([]),historyError=ref(''),historyBusy=ref(false)
async function openHistory(user:User){historyUser.value=user;employeeHistory.value=[];historyError.value='';historyBusy.value=true;try{employeeHistory.value=await request.get(`/users/${user.id}/history`)}catch(e:any){historyError.value=e.message||'记录加载失败'}finally{historyBusy.value=false}}
const searchKeyword = ref('')
const selectedRole = ref('')
const selectedDept = ref('')
const employment=ref('active')
const showAddModal = ref(false)
const showEditModal = ref(false)
const showConfirmModal = ref(false)
const confirmAction = ref<'leave' | 'restore'>('leave')
const confirmUserId = ref(0)

const newUser = ref<CreateUserParams>({
  username: '',
  password: '',
  realName: '',
  phone: '',
  email: '',
  gender: 1,
  roleId: 0,
  deptId: 0,
  status: 1
})

const editUser = ref<UpdateUserParams>({})
const editUserId = ref(0)

const roles = ref([
  { value: '', label: '全部职务' },
  { value: '1', label: '生产经理', deptId: 2 },
  { value: '2', label: '车间主任', deptId: 2 },
  { value: '3', label: '操作工', deptId: 2 },
  { value: '4', label: '质检员', deptId: 3 },
  { value: '5', label: '仓管员', deptId: 4 },
  { value: '6', label: '采购专员', deptId: 5 },
  { value: '7', label: '销售专员', deptId: 6 },
  { value: '8', label: '设备维护员', deptId: 7 },
  { value: '9', label: 'CEO', deptId: 1 },
  { value: '10', label: 'CFO', deptId: 8 },
  { value: '11', label: '人力经理', deptId: 9 }
])

const departments = ref<Department[]>([])

const depts = computed(() => [
  { value: '', label: '全部部门' },
  ...departments.value.map((dept) => ({
    value: String(dept.id),
    label: dept.deptName
  }))
])

const selectableDepts = computed(() => depts.value.filter((dept) => dept.value))

const selectableRoles = computed(() => roles.value.filter((role) => role.value))

const newUserRoleOptions = computed(() => newUser.value.deptId ? getRolesByDept(newUser.value.deptId) : selectableRoles.value)

const editUserRoleOptions = computed(() => getRolesByDept(editUser.value.deptId))

const canSubmitNewUser = computed(() => {
  const roleValue = String(newUser.value.roleId || '')
  const roleInDept = newUserRoleOptions.value.some((role) => role.value === roleValue)
  return Boolean(roleValue) && roleInDept && !isRoleDisabledForNewUser(roleValue)
})

const canSubmitEditUser = computed(() => {
  const roleValue = String(editUser.value.roleId || '')
  const roleInDept = editUserRoleOptions.value.some((role) => role.value === roleValue)
  return Boolean(roleValue) && roleInDept && !isRoleDisabledForEditUser(roleValue)
})

const filteredUsers = computed(() => {
  let result = users.value.filter(u=>employment.value==='all'||(employment.value==='active'?u.status===1&&u.deleted!==1:u.status===0||u.deleted===1))
  if (searchKeyword.value) {
    const keyword = searchKeyword.value.toLowerCase()
    result = result.filter(u =>
      u.realName.toLowerCase().includes(keyword) ||
      u.userCode.toLowerCase().includes(keyword)
    )
  }
  return result
})

async function loadUsers() {
  try{const data=await request.get<Record<string,any>[]>('/roles/manage');roles.value=[{value:'',label:'全部职务'},...data.filter(r=>r.status===1).map(r=>({value:String(r.id),label:r.role_name,deptId:({1:2,2:2,3:2,4:3,5:4,6:5,7:6,8:7,9:1,10:8,11:9} as Record<number,number>)[r.base_role_id]||2}))]}catch(e){console.error(e)}
  try {
    const data = await getAllUsersIncludingDeleted()
    users.value = data
  } catch (error) {
    console.error('Failed to load users:', error)
  }
}

async function loadDepartments() {
  try {
    departments.value = await departmentApi.list()
  } catch (error) {
    console.error('Failed to load departments:', error)
  }
}

function expectedDeptIdByRole(roleId?: number) {
  switch (Number(roleId)) {
    case 9:
      return 1
    case 1:
    case 2:
    case 3:
      return 2
    case 4:
      return 3
    case 5:
      return 4
    case 6:
      return 5
    case 7:
      return 6
    case 8:
      return 7
    case 10:
      return 8
    case 11:
      return 9
    default:
      return 0
  }
}

function syncNewUserDept() {
  const deptId = selectableRoles.value.find(role => Number(role.value) === Number(newUser.value.roleId))?.deptId || 0
  if (deptId) newUser.value.deptId = deptId
}

function syncEditUserDept() {
  const deptId = expectedDeptIdByRole(editUser.value.roleId)
  if (deptId) editUser.value.deptId = deptId
}

function getRolesByDept(deptId?: number) {
  const selectedDeptId = Number(deptId)
  return selectableRoles.value.filter((role) => role.deptId === selectedDeptId)
}

function firstEnabledRoleByDept(deptId?: number, currentUserId?: number) {
  return getRolesByDept(deptId).find((role) => {
    return currentUserId
      ? !isRoleDisabledForEditUser(role.value)
      : !isRoleDisabledForNewUser(role.value)
  })
}

function syncNewUserRoleByDept() {
  newUser.value.roleId = 0
}

function syncEditUserRoleByDept() {
  const currentRole = editUserRoleOptions.value.find((role) => Number(role.value) === Number(editUser.value.roleId))
  if (currentRole && !isRoleDisabledForEditUser(currentRole.value)) {
    return
  }
  const nextRole = firstEnabledRoleByDept(editUser.value.deptId, editUserId.value)
  editUser.value.roleId = nextRole ? Number(nextRole.value) : 0
}

function hasOtherCeo(currentUserId?: number) {
  return users.value.some((user) => user.roleId === 9 && user.deleted !== 1 && user.id !== currentUserId)
}

function isRoleDisabledForNewUser(roleValue: string) {
  return roleValue === '9' && hasOtherCeo()
}

function isRoleDisabledForEditUser(roleValue: string) {
  return roleValue === '9' && hasOtherCeo(editUserId.value)
}

async function loadUsersByRole() {
  if (!selectedRole.value) {
    await loadUsers()
    return
  }
  try {
    const data = await getUsersByRoleId(Number(selectedRole.value))
    users.value = data
  } catch (error) {
    console.error('Failed to load users by role:', error)
  }
}

async function loadUsersByDept() {
  if (!selectedDept.value) {
    await loadUsers()
    return
  }
  try {
    const data = await getUsersByDeptId(Number(selectedDept.value))
    users.value = data
  } catch (error) {
    console.error('Failed to load users by dept:', error)
  }
}

const createdEmployee = ref<User>()
const employeeFaceSaved = ref(false)
const creatingEmployee = ref(false)
const onboardingPhoto=ref(''),onboardingPreview=ref(''),onboardingPhotoError=ref('')
const onboardingFile=ref<HTMLInputElement>()
const onboardingPhotoState=ref<'empty'|'checking'|'valid'|'invalid'>('empty')
let photoSelection=0
function clearOnboardingPhoto(){photoSelection++;onboardingPhotoState.value='empty';onboardingPhoto.value='';onboardingPreview.value='';onboardingPhotoError.value='';if(onboardingFile.value)onboardingFile.value.value=''}
async function selectOnboardingPhoto(event:Event){
 const file=(event.target as HTMLInputElement).files?.[0];clearOnboardingPhoto();const revision=photoSelection
 if(!file)return
 onboardingPhotoState.value='invalid'
 if(!['image/jpeg','image/png'].includes(file.type)||file.size>5*1024*1024){onboardingPhotoError.value='请选择不超过5MB的JPG或PNG照片';return}
 try{const image=await createImageBitmap(file);if(revision!==photoSelection){image.close();return}
 const scale=Math.min(640/image.width,480/image.height,1);const canvas=document.createElement('canvas');canvas.width=Math.max(1,Math.round(image.width*scale));canvas.height=Math.max(1,Math.round(image.height*scale));canvas.getContext('2d')!.drawImage(image,0,0,canvas.width,canvas.height);image.close()
 const url=canvas.toDataURL('image/jpeg',.9);if(url.split(',')[1].length>350000)throw new Error('照片内容过大，请缩小后重新选择')
 onboardingPhoto.value=url.split(',')[1];onboardingPreview.value=url
 onboardingPhotoState.value='checking'
 await request.post('/users/face/photo/check',{photo:onboardingPhoto.value},{suppressFormError:true})
 if(revision===photoSelection)onboardingPhotoState.value='valid'
 }catch(e){if(revision===photoSelection){onboardingPhotoState.value='invalid';onboardingPhotoError.value=e instanceof Error?e.message:'照片读取失败'}}
}
async function handleCreateUser() {
  if(creatingEmployee.value)return
  if(onboardingPhotoState.value==='checking' || onboardingPhotoState.value==='invalid')return
  try {
    if (!canSubmitNewUser.value) {
      alert('请选择该部门下可用的职务')
      return
    }
    const realName = newUser.value.realName.trim()
    if (!realName) {
      alert('请填写姓名')
      return
    }
    creatingEmployee.value=true
    if(onboardingPhoto.value){
      try{await request.post('/users/face/photo/check',{photo:onboardingPhoto.value},{suppressFormError:true})}
      catch(e){onboardingPhotoState.value='invalid';onboardingPhotoError.value=e instanceof Error?e.message:'照片检测失败';return}
    }
    const created = await createUser({
      ...newUser.value,
      username: realName,
      realName,
    })
    createdEmployee.value=created;employeeFaceSaved.value=false
    completeDrafts();showAddModal.value=false
    if(onboardingPhoto.value){
      try{await request.put(`/users/${created.id}/face/photo`,{photo:onboardingPhoto.value,password:''});employeeFaceSaved.value=true}
      catch(e){onboardingPhotoError.value='账号已创建，人脸未录入：'+(e instanceof Error?e.message:'请稍后重试')}
    }
    onboardingPhoto.value='';onboardingPreview.value='';
    await loadUsers()
    newUser.value = {
      username: '',
      password: '',
      realName: '',
      phone: '',
      email: '',
      gender: 1,
      roleId: 0,
      deptId: 0,
      status: 1
    }
  } catch (error) {
    console.error('Failed to create user:', error)
    alert('创建员工失败，可能是工号或姓名已存在')
  } finally { creatingEmployee.value=false }
}

async function handleEditUser(user: User) {
  editUserId.value = user.id
  editUser.value = {
    realName: user.realName,
    phone: user.phone || '',
    email: user.email || '',
    gender: user.gender,
    roleId: user.roleId,
    deptId: user.deptId,
    status: user.status
  }
  showEditModal.value = true
}

async function handleUpdateUser() {
  try {
    if (!canSubmitEditUser.value) {
      alert('请选择该部门下可用的职务')
      return
    }
    await updateUser(editUserId.value, editUser.value)
    completeDrafts();showEditModal.value=false
    await loadUsers()
  } catch (error) {
    console.error('Failed to update user:', error)
    alert('更新用户失败')
  }
}



function handleLeave(userId: number) {
  confirmUserId.value = userId
  confirmAction.value = 'leave'
  showConfirmModal.value = true
}

function handleRestore(userId: number) {
  confirmUserId.value = userId
  confirmAction.value = 'restore'
  showConfirmModal.value = true
}

async function handleConfirm() {
  try {
    if (confirmAction.value === 'leave') {
      await employeeLeave(confirmUserId.value)
    } else {
      await restoreUser(confirmUserId.value)
    }
    showConfirmModal.value = false
    await loadUsers()
  } catch (error) {
    console.error('Operation failed:', error)
    alert('操作失败')
  }
}

function getRoleName(roleId: number) {
  const role = roles.value.find(r => r.value === String(roleId))
  return role ? role.label : '未知'
}

function getDeptName(deptId: number) {
  const dept = departments.value.find(d => d.id === Number(deptId))
  return dept ? dept.deptName : '未知'
}

function getStatusText(status: number) {
  return status === 1 ? '在职' : '离职'
}

function getStatusClass(status: number) {
  return status === 1
    ? 'bg-green-100 text-green-600'
    : 'bg-red-100 text-red-600'
}

onMounted(async () => {
  await Promise.all([loadUsers(), loadDepartments()])
})

const completeDrafts=useFormDrafts({showEditModal:{open:showEditModal,fields:{editUser}, record:()=>editUserId.value}})
</script>

<template>
  <MainLayout>
    <div class="animate-fadeIn"><label class="block mb-4">员工状态<select v-model="employment" class="input w-auto ml-3"><option value="active">在职员工</option><option value="left">离职员工</option><option value="all">全部员工</option></select></label>
      <div class="flex items-center justify-between mb-6">
        <div>
          <h1 class="text-2xl font-bold text-gray-800">员工管理</h1>
          <p class="text-gray-500 mt-1">管理系统用户（员工入职、离职等）</p>
        </div>
        <div class="flex items-center space-x-3">
          <button
            class="flex items-center space-x-2 px-4 py-2 bg-blue-600 text-white rounded-lg hover:bg-blue-700 transition-colors"
            @click="clearOnboardingPhoto();newUser.deptId=0;newUser.roleId=0;showAddModal=true"
          >
            <Plus class="w-4 h-4" />
            <span>新建用户（入职）</span>
          </button>
        </div>
      </div>

      <div class="bg-white rounded-xl shadow-sm border border-gray-100 p-6">
        <div class="flex items-center space-x-4 mb-6">
          <div class="relative flex-1 max-w-md">
            <Search class="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-gray-400" />
            <input
              v-model="searchKeyword"
              type="text"
              placeholder="搜索姓名或工号..."
              class="w-full pl-10 pr-4 py-2 border border-gray-200 rounded-lg text-sm focus:outline-none focus:ring-2 focus:ring-blue-500"
              @keyup.enter="loadUsers"
            />
          </div>
          <select
            v-model="selectedRole"
            class="px-4 py-2 border border-gray-200 rounded-lg text-sm focus:outline-none focus:ring-2 focus:ring-blue-500"
            @change="loadUsersByRole"
          >
            <option v-for="role in roles" :key="role.value" :value="role.value">
              {{ role.label }}
            </option>
          </select>
          <select
            v-model="selectedDept"
            class="px-4 py-2 border border-gray-200 rounded-lg text-sm focus:outline-none focus:ring-2 focus:ring-blue-500"
            @change="loadUsersByDept"
          >
              <option v-for="dept in depts" :key="dept.value" :value="dept.value">
                {{ dept.label }}
              </option>
          </select>
        </div>

        <div class="overflow-x-auto">
          <table class="w-full">
            <thead>
              <tr class="bg-gray-50">
                <th class="px-4 py-3 text-left text-xs font-semibold text-gray-500 uppercase">工号</th>
                <th class="px-4 py-3 text-left text-xs font-semibold text-gray-500 uppercase">姓名</th>
                <th class="px-4 py-3 text-left text-xs font-semibold text-gray-500 uppercase">联系电话</th>
                <th class="px-4 py-3 text-left text-xs font-semibold text-gray-500 uppercase">邮箱</th>
                <th class="px-4 py-3 text-left text-xs font-semibold text-gray-500 uppercase">职务</th>
                <th class="px-4 py-3 text-left text-xs font-semibold text-gray-500 uppercase">部门</th>
                <th class="px-4 py-3 text-left text-xs font-semibold text-gray-500 uppercase">状态</th>
                <th class="px-4 py-3 text-left text-xs font-semibold text-gray-500 uppercase">操作</th>
              </tr>
            </thead>
            <tbody class="divide-y divide-gray-100">
              <tr v-for="user in filteredUsers" :key="user.id" class="hover:bg-gray-50 transition-colors">
                <td class="px-4 py-4">
                  <span class="font-medium text-gray-800">{{ user.userCode }}</span>
                </td>
                <td class="px-4 py-4 text-gray-600">{{ user.realName }}</td>
                <td class="px-4 py-4 text-gray-600">{{ user.phone || '-' }}</td>
                <td class="px-4 py-4 text-gray-600">{{ user.email || '-' }}</td>
                <td class="px-4 py-4 text-gray-600">{{ getRoleName(user.roleId) }}</td>
                <td class="px-4 py-4 text-gray-600">{{ getDeptName(user.deptId) }}</td>
                <td class="px-4 py-4">
                  <span :class="['px-2 py-1 text-xs font-medium rounded-full', getStatusClass(user.status)]">
                    {{ getStatusText(user.status) }}
                  </span>
                </td>
                <td class="px-4 py-4">
                  <div class="flex items-center space-x-3"><button class="link-btn text-sm" @click="openHistory(user)">任职记录</button>
                    <button
                      class="text-blue-600 hover:text-blue-700 text-sm font-medium"
                      @click="handleEditUser(user)"
                    >
                      <Edit class="w-4 h-4 inline" />
                    </button>
                    <FacePhotoEnrollment v-if="faceAdmin && user.status === 1" :employee-id="user.id" :employee-name="user.realName || user.userCode" />
                    <button
                      v-if="user.status === 1"
                      class="text-orange-600 hover:text-orange-700 text-sm font-medium"
                      @click="handleLeave(user.id)"
                    >
                      办理离职
                    </button>
                    <button
                      v-else
                      class="text-green-600 hover:text-green-700 text-sm font-medium"
                      @click="handleRestore(user.id)"
                    >
                      <RotateCcw class="w-4 h-4 inline" />
                    </button>

                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>
    </div>

    <div v-if="historyUser" class="modal-mask"><section class="modal-card max-w-4xl"><div class="flex items-center justify-between mb-4"><div><h2 class="text-xl font-bold">{{historyUser.realName}} · 部门与岗位记录</h2><p class="text-sm text-gray-500 mt-1">工号 {{historyUser.userCode}}；记录由员工资料保存自动生成，保留操作人和当时的部门、岗位名称。</p></div><button class="icon-btn" @click="historyUser=null"><X class="w-5 h-5" /></button></div><p v-if="historyError" role="alert">{{historyError}}</p><p v-if="historyBusy">正在加载任职记录…</p><div v-else class="overflow-x-auto"><table class="data-table"><thead><tr><th>时间 / 操作</th><th>原部门 → 新部门</th><th>原岗位 → 新岗位</th><th>经办人</th></tr></thead><tbody><tr v-for="h in employeeHistory" :key="h.id"><td>{{String(h.created_at).replace('T',' ').slice(0,19)}}<p>{{h.action}}</p></td><td>{{h.old_department}} → {{h.new_department}}</td><td>{{h.old_role}} → {{h.new_role}}</td><td>{{h.actor_name||'系统'}}<p>{{h.actor_code}}</p></td></tr><tr v-if="!employeeHistory.length"><td colspan="4" class="empty-cell">暂无部门岗位变更或确认记录；保存员工资料后自动留痕。</td></tr></tbody></table></div></section></div>
    <Teleport to="body"><div v-if="createdEmployee" class="modal-mask" role="presentation"><section class="modal-card employee-created" role="dialog" aria-modal="true" aria-labelledby="employee-created-title">
      <header class="employee-card-heading"><div class="employee-card-mark" aria-hidden="true">{{createdEmployee.realName?.slice(0,1)}}</div><div><span class="employee-card-state">账号创建成功</span><h2 id="employee-created-title">{{createdEmployee.realName}}</h2></div></header>
      <table class="employee-card-table"><caption class="sr-only">新员工账号信息</caption><tbody>
       <tr><th scope="row">登录工号</th><td class="employee-code">{{createdEmployee.userCode}}</td></tr>
       <tr><th scope="row">所属部门</th><td>{{selectableDepts.find(d=>Number(d.value)===Number(createdEmployee?.deptId))?.label || '未分配'}}</td></tr>
       <tr><th scope="row">职务</th><td>{{selectableRoles.find(r=>Number(r.value)===Number(createdEmployee?.roleId))?.label || '未分配'}}</td></tr>
      </tbody></table>
      <p v-if="onboardingPhotoError" class="onboarding-error" role="alert">{{onboardingPhotoError}}</p><p v-if="employeeFaceSaved" class="employee-face-status" role="status">人脸照片已录入</p>
      <div class="created-actions"><FacePhotoEnrollment v-if="faceAdmin" :employee-id="createdEmployee.id" :employee-name="createdEmployee.realName" label="录入人脸照片" @saved="employeeFaceSaved=true"/><button type="button" @click="createdEmployee=undefined">完成</button></div>
    </section></div></Teleport>
    <div v-if="showAddModal" class="modal-mask fixed inset-0 bg-black bg-opacity-50 flex items-center justify-center z-50" data-business-form>
      <div class="modal-card onboarding-dialog">
        <div class="flex items-center justify-between mb-4">
          <h2 class="text-xl font-bold text-gray-800">新建用户（员工入职）</h2>
          <button @click="showAddModal = false" class="text-gray-400 hover:text-gray-600">
            <X class="w-6 h-6" />
          </button>
        </div>
        <div class="onboarding-grid">
          <div>
            <label class="block text-sm font-medium text-gray-700 mb-1">* 姓名</label>
            <input v-model="newUser.realName" type="text" class="w-full px-3 py-2 border border-gray-200 rounded-lg focus:outline-none focus:ring-2 focus:ring-blue-500" />
          </div>
          <div>
            <label class="block text-sm font-medium text-gray-700 mb-1">联系电话</label>
            <input v-model="newUser.phone" type="text" class="w-full px-3 py-2 border border-gray-200 rounded-lg focus:outline-none focus:ring-2 focus:ring-blue-500" placeholder="例如：13800000000" />
          </div>
          <div>
            <label class="block text-sm font-medium text-gray-700 mb-1">* 初始密码</label>
            <input v-model="newUser.password" type="password" class="w-full px-3 py-2 border border-gray-200 rounded-lg focus:outline-none focus:ring-2 focus:ring-blue-500" />
          </div>
          <div>
            <label class="block text-sm font-medium text-gray-700 mb-1">邮箱</label>
            <input v-model="newUser.email" type="email" class="w-full px-3 py-2 border border-gray-200 rounded-lg focus:outline-none focus:ring-2 focus:ring-blue-500" placeholder="例如：name@example.com" />
          </div>
          <div>
            <label class="block text-sm font-medium text-gray-700 mb-1">* 部门</label>
            <select v-model="newUser.deptId" class="w-full px-3 py-2 border border-gray-200 rounded-lg focus:outline-none focus:ring-2 focus:ring-blue-500" @change="syncNewUserRoleByDept">
              <option :value="0">请选择部门</option><option v-for="dept in selectableDepts" :key="dept.value" :value="Number(dept.value)">
                {{ dept.label }}
              </option>
            </select>
          </div>
          <div>
            <label class="block text-sm font-medium text-gray-700 mb-1">* 职务</label>
            <select v-model="newUser.roleId" class="w-full px-3 py-2 border border-gray-200 rounded-lg focus:outline-none focus:ring-2 focus:ring-blue-500" @change="syncNewUserDept">
              <option :value="0">请选择职务</option><option v-for="role in newUserRoleOptions" :key="role.value" :value="Number(role.value)" :disabled="isRoleDisabledForNewUser(role.value)">
                {{ role.label }}
              </option>
            </select>
          </div><div v-if="faceAdmin" class="onboarding-photo">
<label>照片</label>
<input ref="onboardingFile" class="onboarding-file-hidden" type="file" accept="image/jpeg,image/png" :disabled="creatingEmployee" @change="selectOnboardingPhoto"/>
<button v-if="!onboardingPreview" type="button" class="onboarding-upload" :disabled="creatingEmployee" @click="onboardingFile?.click()">点击上传员工面部照片</button>
<div v-else class="onboarding-photo-selected">
<p class="onboarding-reselect">点击照片重新选择</p>
<div class="onboarding-photo-preview"><button type="button" class="onboarding-check-preview" :class="{invalid:onboardingPhotoState==='invalid',valid:onboardingPhotoState==='valid'}" :disabled="creatingEmployee" aria-label="重新选择员工照片" @click="onboardingFile?.click()"><img :src="onboardingPreview" alt="待录入员工照片"/><span v-if="onboardingPhotoState==='invalid'" aria-hidden="true">×</span><span v-if="onboardingPhotoState==='valid'" aria-hidden="true" class="photo-valid-check">✓</span></button><button type="button" class="onboarding-photo-delete" :disabled="creatingEmployee" aria-label="删除照片" title="删除照片" @click="clearOnboardingPhoto">×</button></div>
<p v-if="onboardingPhotoState==='checking'" role="status">正在检测照片…</p>
</div>
<p v-if="onboardingPhotoError" role="alert" class="onboarding-error">{{onboardingPhotoError}}</p>
</div>
</div>
        <div class="flex justify-end space-x-3 mt-6">
          <button @click="showAddModal = false" class="px-4 py-2 text-gray-600 hover:bg-gray-100 rounded-lg transition-colors">取消</button>
          <button @click="handleCreateUser" :disabled="creatingEmployee || !canSubmitNewUser || onboardingPhotoState==='checking' || onboardingPhotoState==='invalid'" class="px-4 py-2 bg-blue-600 text-white rounded-lg hover:bg-blue-700 transition-colors flex items-center disabled:cursor-not-allowed disabled:opacity-50">
            <Check class="w-4 h-4 mr-2" />
            <span>{{creatingEmployee ? '正在创建…' : '创建账号'}}</span>
          </button>
        </div>
      </div>
    </div>

    <div v-if="showEditModal" class="modal-mask fixed inset-0 bg-black bg-opacity-50 flex items-center justify-center z-50" data-business-form>
      <div class="modal-card bg-white rounded-xl shadow-lg w-full max-w-md p-6">
        <div class="flex items-center justify-between mb-4">
          <h2 class="text-xl font-bold text-gray-800">编辑用户</h2>
          <button @click="showEditModal = false" class="text-gray-400 hover:text-gray-600">
            <X class="w-6 h-6" />
          </button>
        </div>
        <div class="space-y-4">
          <div>
            <label class="block text-sm font-medium text-gray-700 mb-1">姓名</label>
            <input v-model="editUser.realName" type="text" class="w-full px-3 py-2 border border-gray-200 rounded-lg focus:outline-none focus:ring-2 focus:ring-blue-500" />
          </div>
          <div>
            <label class="block text-sm font-medium text-gray-700 mb-1">手机号</label>
            <input v-model="editUser.phone" type="text" class="w-full px-3 py-2 border border-gray-200 rounded-lg focus:outline-none focus:ring-2 focus:ring-blue-500" />
          </div>
          <div>
            <label class="block text-sm font-medium text-gray-700 mb-1">邮箱</label>
            <input v-model="editUser.email" type="text" class="w-full px-3 py-2 border border-gray-200 rounded-lg focus:outline-none focus:ring-2 focus:ring-blue-500" />
          </div>
          <div>
            <label class="block text-sm font-medium text-gray-700 mb-1">部门</label>
            <select v-model="editUser.deptId" class="w-full px-3 py-2 border border-gray-200 rounded-lg focus:outline-none focus:ring-2 focus:ring-blue-500" @change="syncEditUserRoleByDept">
              <option v-for="dept in selectableDepts" :key="dept.value" :value="Number(dept.value)">
                {{ dept.label }}
              </option>
            </select>
          </div>
          <div>
            <label class="block text-sm font-medium text-gray-700 mb-1">职务</label>
            <select v-model="editUser.roleId" class="w-full px-3 py-2 border border-gray-200 rounded-lg focus:outline-none focus:ring-2 focus:ring-blue-500" @change="syncEditUserDept">
              <option v-for="role in editUserRoleOptions" :key="role.value" :value="Number(role.value)" :disabled="isRoleDisabledForEditUser(role.value)">
                {{ role.label }}
              </option>
            </select>
          </div>
        </div>
        <div class="flex justify-end space-x-3 mt-6">
          <button @click="showEditModal = false" class="px-4 py-2 text-gray-600 hover:bg-gray-100 rounded-lg transition-colors">取消</button>
          <button @click="handleUpdateUser" :disabled="!canSubmitEditUser" class="px-4 py-2 bg-blue-600 text-white rounded-lg hover:bg-blue-700 transition-colors disabled:cursor-not-allowed disabled:opacity-50">保存</button>
        </div>
      </div>
    </div>

    <div v-if="showConfirmModal" class="modal-mask fixed inset-0 bg-black bg-opacity-50 flex items-center justify-center z-50" data-business-form>
      <div class="modal-card bg-white rounded-xl shadow-lg w-full max-w-sm p-6">
        <div class="text-center">
          <div class="w-16 h-16 bg-orange-100 rounded-full flex items-center justify-center mx-auto mb-4">
            <Trash2 v-if="confirmAction === 'leave'" class="w-8 h-8 text-orange-600" />
            <RotateCcw v-else class="w-8 h-8 text-green-600" />
          </div>
          <h2 class="text-xl font-bold text-gray-800 mb-2">
            {{ confirmAction === 'leave' ? '确认离职' : '确认恢复' }}
          </h2>
          <p class="text-gray-600 mb-6">
            {{ confirmAction === 'leave' ? '确定要将该员工标记为离职吗？此操作不会删除数据。' : '确定要恢复该员工吗？' }}
          </p>
          <div class="flex justify-center space-x-3">
            <button @click="showConfirmModal = false" class="px-4 py-2 text-gray-600 hover:bg-gray-100 rounded-lg transition-colors">取消</button>
            <button
              @click="handleConfirm"
              :class="['px-4 py-2 text-white rounded-lg transition-colors', confirmAction === 'leave' ? 'bg-orange-600 hover:bg-orange-700' : 'bg-green-600 hover:bg-green-700']"
            >
              {{ confirmAction === 'leave' ? '确认离职' : '确认恢复' }}
            </button>
          </div>
        </div>
      </div>
    </div>
  </MainLayout>
</template>

<style scoped>
.employee-created { box-sizing:border-box;width:min(500px,calc(100vw - 32px));padding:28px;border:1px solid #e4dbce;border-radius:16px;background:#fffefa;color:#403a31;box-shadow:0 20px 70px #30241824; }
.employee-card-heading { display:flex;align-items:center;gap:16px;padding-bottom:24px; }
.employee-card-mark { display:grid;place-items:center;width:60px;height:60px;flex-shrink:0;border-radius:14px;background:#efe6d8;color:#92734c;font-size:26px;font-weight:600; }
.employee-card-state { color:#528568;font-size:12px; }
.employee-card-heading h2 { margin:5px 0 0;font-size:25px;font-weight:650;line-height:1.4; }
.employee-card-table { width:100%;border-collapse:collapse;font-size:14px; }
.employee-card-table th,.employee-card-table td { padding:15px 16px;border:1px solid #e8e2d8; }
.employee-card-table th { width:112px;text-align:left;background:#f7f3ed;font-weight:500;color:#827566; }
.employee-card-table td { background:white; }
.employee-card-table .employee-code { font-size:23px;letter-spacing:2px;font-weight:650;color:#806040;font-variant-numeric:tabular-nums; }
.created-actions { display:flex;align-items:center;justify-content:flex-end;flex-wrap:wrap;gap:12px;margin-top:24px; }
.created-actions>button { padding:10px 20px;background:#92734c;color:white;border:1px solid #92734c;border-radius:8px;font-size:14px; }
.employee-face-status { color:#528568;font-size:13px;margin-top:16px; }

.onboarding-dialog { width:min(720px,calc(100vw - 32px));max-width:720px;padding:26px 28px;background:#fffefa;border-radius:12px;max-height:90vh;overflow:auto; }
.onboarding-grid { display:grid;grid-template-columns:1fr 1fr;gap:18px 24px; }
.onboarding-grid label { display:block;font-size:13px;color:#70675b;margin-bottom:7px; }
.onboarding-grid input,.onboarding-grid select { width:100%;min-height:38px;border:1px solid #ddd8cf;border-radius:6px;padding:8px 11px;background:white; }
.onboarding-grid input:focus,.onboarding-grid select:focus{outline:2px solid #b79a7133;border-color:#a98a63}
.onboarding-photo { grid-column:1/-1; }.onboarding-photo label>span { color:#999084;font-size:12px; }
.onboarding-upload { position:relative;display:flex!important;align-items:center;justify-content:center;min-height:56px;border:1px dashed #cbbba7;border-radius:6px;background:#faf7f1;cursor:pointer; }
.onboarding-upload input { position:absolute;inset:0;opacity:0;cursor:pointer; }
.onboarding-photo-preview{display:flex;gap:16px;align-items:center;margin:10px 0}.onboarding-photo-preview img{width:72px;height:72px;object-fit:contain;border-radius:6px}.onboarding-photo-preview button{font-size:13px;color:#9b5447}
.onboarding-error { color:#a0352d;font-size:13px;line-height:1.6;margin-top:10px; }
@media(max-width:600px){.onboarding-dialog{padding:22px}.onboarding-grid{grid-template-columns:1fr;gap:14px}}

.onboarding-check-preview { position:relative;overflow:hidden;border-radius:6px; }
.onboarding-check-preview.invalid img { filter:blur(5px); }
.onboarding-check-preview span { position:absolute;inset:0;display:grid;place-items:center;font-size:44px;font-weight:600;color:#b7473e; }

.onboarding-file-hidden { display:none; }
.onboarding-grid .onboarding-upload { width:100%;color:#8a8072;font-size:13px; }
.onboarding-reselect { font-size:12px;color:#39352f;margin:8px 0; }
.onboarding-photo-preview .onboarding-check-preview { padding:0;border:0;background:transparent; }
.onboarding-check-preview.valid img,.onboarding-check-preview.invalid img { filter:blur(5px); }
.onboarding-check-preview .photo-valid-check { color:#278658; }
.onboarding-photo-preview { position:relative;display:inline-flex;gap:0;overflow:visible;margin-top:12px; }
.onboarding-photo-preview .onboarding-photo-delete { position:absolute;top:-8px;right:-8px;width:22px;height:22px;padding:0;display:grid;place-items:center;border:2px solid white;border-radius:50%;background:#c64943;color:white;font-size:17px;line-height:1;box-shadow:0 1px 4px #0002;z-index:2; }
.onboarding-photo-preview .onboarding-photo-delete:hover { background:#ad3530; }
.onboarding-photo-preview .onboarding-photo-delete:focus-visible { outline:2px solid #c64943;outline-offset:2px; }
</style>