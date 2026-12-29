<script setup>
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { registerPsych } from '@/api/auth'
import { ROLE } from '@/utils/constants'

/**
 * 心理老师注册（任务10）。
 *
 * ── 为什么要有邀请码 ──
 *
 * 这个角色能看到**全校**学生的测评与高危工单。学生注册只能看到自己的数据，
 * 辅导员注册至少还被学院范围扣着；心理老师没有任何范围边界，
 * 所以入口必须收住。邀请码走服务端配置（app.psych.register.invite-code），
 * 前端这里只负责把它传上去、并把"码不对"翻译成一句人话。
 *
 * ── 为什么不填学院/年级 ──
 *
 * 表单里刻意没有这两项。填了会让人以为"我只管这个学院"，
 * 而实际上这一端的数据范围是"全校 + 推给我的"。少填两项，
 * 也就少一次"我是不是填错了范围"的犹豫。
 */

const router = useRouter()

const formRef = ref(null)
const loading = ref(false)

const form = reactive({
  phone: '',
  realName: '',
  department: '',
  inviteCode: '',
  password: '',
  confirm: '',
})

const rules = {
  phone: [
    { required: true, message: '请输入手机号', trigger: 'blur' },
    { pattern: /^1[3-9]\d{9}$/, message: '手机号格式不正确', trigger: 'blur' },
  ],
  realName: [{ required: true, message: '请输入姓名', trigger: 'blur' }],
  inviteCode: [{ required: true, message: '请输入邀请码', trigger: 'blur' }],
  password: [
    { required: true, message: '请设置密码', trigger: 'blur' },
    { min: 6, max: 32, message: '密码为 6~32 位', trigger: 'blur' },
  ],
  confirm: [
    { required: true, message: '请再输入一次密码', trigger: 'blur' },
    {
      validator: (_rule, value, cb) => {
        if (value !== form.password) cb(new Error('两次输入的密码不一致'))
        else cb()
      },
      trigger: 'blur',
    },
  ],
}

async function onSubmit() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return

  loading.value = true
  try {
    await registerPsych({
      phone: form.phone,
      realName: form.realName,
      department: form.department || undefined,
      inviteCode: form.inviteCode,
      password: form.password,
    })
    ElMessage.success('注册成功，请用手机号登录')
    // 带上角色参数跳到登录页，否则用户还得自己再点一次"心理老师"才能登进来
    router.replace({ name: 'login', query: { role: ROLE.PSYCH } })
  } catch {
    // 邀请码错误等提示已由拦截器弹出
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="pr">
    <div class="pr__card">
      <h1 class="pr__title">心理老师注册</h1>
      <p class="pr__sub">
        这个入口用于校内心理中心的老师开通账号。注册后可以看到全校的测评情况与预约。
      </p>

      <el-form
        ref="formRef"
        :model="form"
        :rules="rules"
        label-position="top"
        size="large"
        @submit.prevent="onSubmit"
      >
        <el-form-item label="手机号" prop="phone">
          <el-input v-model="form.phone" maxlength="11" placeholder="用于登录" clearable />
        </el-form-item>

        <el-form-item label="姓名" prop="realName">
          <el-input v-model="form.realName" maxlength="20" placeholder="老师本人姓名" />
        </el-form-item>

        <el-form-item label="部门（可不填）">
          <el-input v-model="form.department" maxlength="50" placeholder="如：学生心理健康教育中心" />
        </el-form-item>

        <el-form-item label="邀请码" prop="inviteCode">
          <el-input
            v-model="form.inviteCode"
            maxlength="32"
            placeholder="由中心管理员发放"
            show-password
          />
          <div class="pr__hint">
            没有邀请码请联系中心管理员。邀请码用于确认"确实是中心的人"，
            因为这一端能看到全校的高危名单。
          </div>
        </el-form-item>

        <el-form-item label="设置密码" prop="password">
          <el-input v-model="form.password" type="password" show-password maxlength="32" />
        </el-form-item>

        <el-form-item label="再输入一次" prop="confirm">
          <el-input
            v-model="form.confirm"
            type="password"
            show-password
            maxlength="32"
            @keyup.enter="onSubmit"
          />
        </el-form-item>

        <el-button type="primary" class="pr__submit" :loading="loading" @click="onSubmit">
          {{ loading ? '注册中…' : '注册' }}
        </el-button>
      </el-form>

      <div class="pr__back">
        <el-link type="primary" :underline="false" @click="router.push({ name: 'login' })">
          返回登录
        </el-link>
      </div>
    </div>
  </div>
</template>

<style scoped>
.pr {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 40px 16px;
  background: var(--xy-bg, #f5f7f9);
}

.pr__card {
  width: 100%;
  max-width: 460px;
  padding: 32px 32px 24px;
  background: #fff;
  border-radius: var(--xy-radius, 16px);
  box-shadow: 0 8px 40px rgb(0 0 0 / 6%);
}

.pr__title {
  margin: 0 0 8px;
  font-size: 20px;
  font-weight: 600;
  color: var(--xy-text);
}

.pr__sub {
  margin: 0 0 24px;
  font-size: 13px;
  line-height: 1.8;
  color: var(--xy-text-muted);
}

.pr__hint {
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.7;
  color: var(--xy-text-muted);
}

.pr__submit {
  width: 100%;
  margin-top: 8px;
}

.pr__back {
  margin-top: 16px;
  text-align: center;
}
</style>