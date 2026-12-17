<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { fetchRegistration, register } from '@/api/auth'
import { ApiError } from '@/api/http'
import { setCurrentUser } from '@/auth/session'
import FormField from '@/components/FormField.vue'
import AuthPage from './AuthPage.vue'
import { checkPassword, checkUsername } from './validation'

const route = useRoute()
const router = useRouter()

// 发给朋友的链接可以带上邀请码：/register?code=…，打开后自动填好
const linkCode = typeof route.query.code === 'string' ? route.query.code : ''
// 注册是否开放；查询完成前为 null，不显示表单，免得注册关闭时表单闪一下
const open = ref<boolean | null>(null)
const inviteRequired = ref(false)
const form = reactive({ inviteCode: linkCode, username: '', password: '', confirm: '' })
const errors = reactive<{
  inviteCode?: string
  username?: string
  password?: string
  confirm?: string
  form?: string
}>({})
const submitting = ref(false)

onMounted(async () => {
  try {
    const registration = await fetchRegistration()
    inviteRequired.value = registration.inviteRequired
    open.value = registration.open
  } catch {
    // 查不到时照常显示表单，提交时会显示原因
    open.value = true
  }
})

function validate() {
  errors.inviteCode = inviteRequired.value && form.inviteCode.trim() === '' ? '请输入邀请码' : undefined
  errors.username = checkUsername(form.username)
  errors.password = checkPassword(form.password)
  errors.confirm = form.confirm === form.password ? undefined : '两次输入的密码不一致'
  errors.form = undefined
  return !errors.inviteCode && !errors.username && !errors.password && !errors.confirm
}

async function onSubmit() {
  if (submitting.value || !validate()) {
    return
  }
  submitting.value = true
  try {
    const user = await register({
      username: form.username.trim(),
      password: form.password,
      // 浏览器的时区静默提交，界面上不提示（ui.md 5.1）
      timezone: Intl.DateTimeFormat().resolvedOptions().timeZone,
      inviteCode: form.inviteCode.trim() || undefined,
    })
    setCurrentUser(user)
    // 注册成功后进入今天页，新用户看到空状态
    await router.replace('/')
  } catch (e) {
    if (e instanceof ApiError && e.code === 'USERNAME_TAKEN') {
      errors.username = e.message
    } else if (e instanceof ApiError && e.code === 'INVITE_CODE_INVALID') {
      // 打开页面时没查到要邀请码的，这时才显示这一栏
      inviteRequired.value = true
      errors.inviteCode = e.message
    } else if (e instanceof ApiError && e.code === 'REGISTRATION_CLOSED') {
      open.value = false
    } else {
      errors.form = e instanceof ApiError ? e.message : '注册失败，请重试'
    }
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <AuthPage
    title="注册"
    :submit-label="open ? '注册并开始' : undefined"
    :submitting="submitting"
    :form-error="errors.form"
    @submit="onSubmit"
  >
    <FormField v-if="inviteRequired" id="invite-code" label="邀请码" :error="errors.inviteCode">
      <el-input id="invite-code" v-model="form.inviteCode" autocomplete="off" :autofocus="!linkCode" />
    </FormField>
    <FormField id="username" label="用户名" :error="errors.username">
      <el-input
        id="username"
        v-model="form.username"
        autocomplete="username"
        :autofocus="!inviteRequired || !!linkCode"
      />
    </FormField>
    <FormField id="password" label="密码" hint="至少 8 位" :error="errors.password">
      <el-input id="password" v-model="form.password" type="password" autocomplete="new-password" />
    </FormField>
    <FormField id="confirm" label="确认密码" :error="errors.confirm">
      <el-input id="confirm" v-model="form.confirm" type="password" autocomplete="new-password" />
    </FormField>
    <template #after-submit>
      <p class="agreement">
        注册即表示同意<a href="/terms" target="_blank">《用户协议》</a>和<a href="/privacy" target="_blank">《隐私政策》</a>
      </p>
    </template>
    <template #closed>
      <p v-if="open === false" class="closed">暂未开放注册</p>
    </template>
    <template #switch>
      已有账号？<RouterLink to="/login">登录</RouterLink>
    </template>
  </AuthPage>
</template>

<style scoped>
.agreement {
  color: var(--wg-text-muted);
  font-size: 13px;
}

.closed {
  color: var(--wg-text-muted);
  font-size: 15px;
}
</style>
