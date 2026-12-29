<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { getClasses } from '@/api/auth'
import { useUserStore } from '@/stores/user'
import { DEMO_ACCOUNTS, DEMO_PASSWORD } from '@/mock/data/students'
import { ROLE } from '@/utils/constants'
import { SHOW_DEMO } from '@/utils/env'

/**
 * 注册页（学生 / 辅导员两个 Tab）。
 *
 * 四条设计要点：
 *
 * 1. **账号标识是手机号**，学生与辅导员都是。学生不再需要学号 ——
 *    学籍库是"谁应该在这里"的名单，不是"谁能登录"的账号源。
 *
 * 2. **学生注册校验的是班级归属**，不是身份：提交的「学院 + 年级 + 班级」
 *    必须能在学籍库中匹配到。姓名是自由填写，不做校验。
 *    校验带来的好处是辅导员的按班统计不会出现归属不明的学生；
 *    代价是**填对三个下拉就能注册**——下拉选项本身来自学籍库，
 *    所以这是有意的开放性，不是疏漏（见下方提示块）。
 *
 * 3. **辅导员注册必须填邀请码**，全平台统一为配置里的固定口令
 *    （后端 app.counselor.register.invite-code，本文件用 DEMO_INVITE_CODE 对齐）。
 *    要看清它的分量：这是个**演示用的固定口令**，页面自己就写出来了，
 *    挡的是随手填表的人，不是攻击者。真正的边界仍是那句
 *    "填对学院 + 年级就能看到该院该年级全部学生的风险数据（含高危工单）"——
 *    这个代价没有因为加了必填码而消失，它仍是与原始需求文档冲突的主动取舍。
 *
 * 4. **学生必须勾选知情同意书**，按钮在勾选前禁用 —— 不是"点了再弹窗提醒"。
 *    心理健康数据的采集必须有明确同意，这是底线。
 *    辅导员表单不设此勾选框：他勾的是自己信息的采集，而他要去采集**别人**的数据 ——
 *    这件事的合规依据在个人信息保护政策与授权流程里，不是这个勾选框能代替的。
 */

/**
 * 辅导员注册用的固定邀请码。
 *
 * ⚠️ 必须与后端 `application.yml` 的 `app.counselor.register.invite-code`
 * （以及 mock 的 `POST /auth/counselor/register`）保持一致。前端拿不到后端配置，
 * 只能各写一份 —— 改一处就要改三处，所以在这里点名。
 *
 * 它是**故意显示出来**的（表单占位符 + 提示块）：演示时没有别的来源，
 * 藏在文档里的口令等于没有口令。作用是让"随手填一张表"变成"知道这是辅导员入口"，
 * 不是访问控制 —— 访问控制没有做成，见文件头注释第 3 条。
 */
const DEMO_INVITE_CODE = 'ADMIN'

const router = useRouter()
const userStore = useUserStore()

const formRef = ref(null)
const loading = ref(false)
const policyVisible = ref(false)
const role = ref(ROLE.STUDENT)

const form = reactive({
  phone: '',
  realName: '',
  college: '',
  grade: '',
  className: '',
  inviteCode: '',
  password: '',
  confirmPassword: '',
  agreePrivacy: false,
})

const showDemo = SHOW_DEMO
const demoStudent = DEMO_ACCOUNTS.studentA

/* ── 班级选项：与后端注册校验同源 ────────────────────────────────────── */

const classOptions = ref([])
const optionsLoading = ref(false)
const optionsFailed = ref(false)

async function loadClasses() {
  optionsLoading.value = true
  optionsFailed.value = false
  try {
    classOptions.value = await getClasses()
  } catch {
    optionsFailed.value = true
    classOptions.value = []
  } finally {
    optionsLoading.value = false
  }
}

onMounted(loadClasses)

const colleges = computed(() => [...new Set(classOptions.value.map((o) => o.college))])

/** 年级跟着学院走。选项里没有的年级不该出现，否则选了也提交不过 */
const grades = computed(() => [
  ...new Set(classOptions.value.filter((o) => o.college === form.college).map((o) => o.grade)),
])

const classNames = computed(() => [
  ...new Set(
    classOptions.value
      .filter((o) => o.college === form.college && o.grade === form.grade)
      .map((o) => o.className),
  ),
])

/*
 * 上级变了，**只清掉在新上级下不再有效的下级**；清扫必须**按依赖顺序级联**。
 *
 * 为什么必须清：选项列表是 computed 出来的，换了学院之后原来的班级名
 * 不在选项里了，但 form.className 里那个字符串**还在** —— 表单会带着一个
 * 界面上看不见的旧班级提交，后端返回"班级不在学籍库中"，
 * 而用户盯着下拉框一脸茫然。
 *
 * 为什么是"判断后再清"而不是无条件清空：无条件清空会让 fillDemo()
 * 失效 —— watch 的回调是**排队到渲染前**执行的，不是同步的，
 * 所以 fillDemo 里连写的 college/grade/className 会被排队中的回调按
 * 顺序抹掉，表现是"一键填充后班级空了"。
 * 按有效性判断还顺带保住一个正确行为：改学院时如果原来选的年级
 * 在新学院下也存在，就不该把它清掉。
 *
 * ⚠️ 必须是**一个** watcher，不能拆成"college 一个、grade 一个"。
 * 拆开的写法有一个隐蔽漏洞：
 *     学院 A → B，而年级 G 在 A、B 下都存在（例如两个学院都有 2023~2026），
 *     那么 grade 的值没有变化，**监听 grade 的那个 watcher 根本不会触发**，
 *     于是班级字段留着 B 学院下根本不存在的旧班级。
 * 实测过：计算机学院/2026/软件工程2601班 → 改成文学院后，
 * 界面显示"文学院 · 2026 · 软件工程2601班"，这个组合在库里不存在。
 * 合成一个 watcher、在里面按"先年级后班级"的顺序串行清扫，
 * 就把这条隐式依赖写成了显式的。
 */
watch([() => form.college, () => form.grade], () => {
  // 第一步：年级失效则清空。用 if 跳过后续步骤，
  // 因为下面那次赋值会再次触发本 watcher（第二次进来时 grade 已是 ''）
  if (form.grade && !grades.value.includes(form.grade)) {
    form.grade = ''
    form.className = ''
    return
  }
  // 第二步：年级有效（或尚未选）时，再校验班级
  if (form.className && !classNames.value.includes(form.className)) {
    form.className = ''
  }
})

/* ── 表单校验 ─────────────────────────────────────────────────────────── */

const validateConfirm = (rule, value, callback) => {
  if (value !== form.password) callback(new Error('两次输入的密码不一致'))
  else callback()
}

/*
 * 按角色给规则：同一个 form 承载两张表单，辅导员没有 className。
 * 写成 computed 而不是两套 form —— 切换角色时保留已填的手机号/密码，
 * 只清掉角色特有的归属字段（见 switchRole）。
 */
const rules = computed(() => ({
  phone: [
    { required: true, message: '请输入手机号', trigger: 'blur' },
    { pattern: /^1[3-9]\d{9}$/, message: '手机号格式不正确', trigger: 'blur' },
  ],
  realName: [
    { required: true, message: '请输入真实姓名', trigger: 'blur' },
    { min: 2, max: 20, message: '姓名长度应为 2~20 个字', trigger: 'blur' },
  ],
  college: [{ required: true, message: '请选择学院', trigger: 'change' }],
  grade: [{ required: true, message: '请选择年级', trigger: 'change' }],
  className:
    role.value === ROLE.STUDENT
      ? [{ required: true, message: '请选择班级', trigger: 'change' }]
      : [],
  // 邀请码反过来：只有辅导员要填。必填是**前后端各拦一次**——
  // 前端拦是为了当场提示，后端拦才是真的（curl 直接打接口一样会被拒）
  inviteCode:
    role.value === ROLE.COUNSELOR
      ? [{ required: true, message: '请输入邀请码', trigger: 'blur' }]
      : [],
  password: [
    { required: true, message: '请设置密码', trigger: 'blur' },
    { min: 6, max: 32, message: '密码长度应为 6~32 位', trigger: 'blur' },
  ],
  confirmPassword: [
    { required: true, message: '请再次输入密码', trigger: 'blur' },
    { validator: validateConfirm, trigger: 'blur' },
  ],
}))

/** 勾选前不允许提交——把同意做成前置条件，而不是事后确认。仅学生需要 */
const canSubmit = computed(() => (role.value === ROLE.STUDENT ? form.agreePrivacy : true))

const isStudent = computed(() => role.value === ROLE.STUDENT)

function switchRole(next) {
  if (role.value === next) return
  role.value = next
  // 班级是学生特有的归属字段，切到辅导员要清掉，否则会带着隐藏值提交
  form.className = ''
  // 邀请码反过来是辅导员特有的，切到学生同样清掉（不清也不会提交，见 onSubmit，
  // 但留着一个看不见的值，下次切回来会以为"填过了"）
  form.inviteCode = ''
  form.agreePrivacy = false
  formRef.value?.clearValidate()
}

/**
 * 演示便利：一键填入固定邀请码，与登录页"点击填充演示账号"同一套思路。
 * 顺手清掉这一项的校验态，否则刚点过"提交"的红色提示会留在那里。
 */
function fillInviteCode() {
  form.inviteCode = DEMO_INVITE_CODE
  formRef.value?.clearValidate('inviteCode')
}

function fillDemo() {
  form.phone = demoStudent.phone
  form.realName = demoStudent.realName
  form.college = demoStudent.college
  form.grade = demoStudent.grade
  // 这三级下都在学籍库里，上面的 watch 不会把它们清掉（见那段注释）
  form.className = demoStudent.className
  form.password = DEMO_PASSWORD
  form.confirmPassword = DEMO_PASSWORD
  form.agreePrivacy = true
  formRef.value?.clearValidate()
}

async function onSubmit() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return
  if (role.value === ROLE.STUDENT && !form.agreePrivacy) {
    ElMessage.warning('请先阅读并同意《隐私政策》与《测评知情同意书》')
    return
  }

  loading.value = true
  try {
    const common = {
      phone: form.phone,
      realName: form.realName,
      college: form.college,
      grade: form.grade,
      password: form.password,
    }
    if (role.value === ROLE.STUDENT) {
      await userStore.register({ ...common, className: form.className, agreePrivacy: true })
      ElMessage.success('注册成功，已为你自动登录')
      router.replace('/student/home')
    } else {
      await userStore.registerCounselor({
        ...common,
        // 必填（上面的 rules 已经拦过空值）。只 trim，不再折叠成 undefined：
        // 后端现在按"必填"处理，送空串会得到"邀请码错误"，不如让前端先说清楚
        inviteCode: form.inviteCode.trim(),
      })
      ElMessage.success('注册成功，已为你自动登录')
      router.replace('/counselor/dashboard')
    }
  } catch {
    // 手机号已注册 / 班级不在学籍库 等业务错误由响应拦截器统一提示
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="register">
    <div class="register__card">
      <div class="register__head">
        <div class="register__logo">
          <el-icon :size="22"><FirstAidKit /></el-icon>
        </div>
        <div>
          <h1 class="register__title">{{ isStudent ? '学生注册' : '辅导员注册' }}</h1>
          <p class="register__subtitle">使用手机号注册，登录也用手机号</p>
        </div>
      </div>

      <el-radio-group :model-value="role" class="register__roles" @update:model-value="switchRole">
        <el-radio-button :value="ROLE.STUDENT">学生</el-radio-button>
        <el-radio-button :value="ROLE.COUNSELOR">辅导员</el-radio-button>
      </el-radio-group>

      <el-alert
        v-if="optionsFailed"
        type="warning"
        :closable="false"
        class="register__tip"
        title="班级选项加载失败，请检查后端服务后重试。"
      >
        <template #default>
          <el-link type="primary" :underline="false" @click="loadClasses">重新加载</el-link>
        </template>
      </el-alert>

      <el-alert v-else type="info" :closable="false" class="register__tip">
        <!--
          这处提示是**刻意**的：开放注册带来一个真实的隐私代价，
          不在界面上说清楚，它就只是代码里的一行配置。
        -->
        <template #title>
          <template v-if="isStudent">
            选择你所在学院、年级与班级即可注册（选项来自学籍库），无需学号。
          </template>
          <template v-else>
            填写手机号、管辖的学院与年级，并输入邀请码即可注册（演示口令
            <strong>{{ DEMO_INVITE_CODE }}</strong>）。
            注册后你能看到该学院该年级<strong>全部学生</strong>的测评风险信息，
            请仅在履行心理关怀职责时使用。
          </template>
        </template>
      </el-alert>

      <el-form
        ref="formRef"
        :model="form"
        :rules="rules"
        label-position="top"
        size="large"
        @submit.prevent="onSubmit"
      >
        <el-form-item label="手机号" prop="phone">
          <el-input v-model="form.phone" placeholder="请输入手机号，登录时也用它" clearable />
        </el-form-item>

        <el-form-item label="真实姓名" prop="realName">
          <el-input v-model="form.realName" placeholder="请输入真实姓名" clearable />
        </el-form-item>

        <div class="register__row">
          <el-form-item label="学院" prop="college">
            <!-- filterable 是必要的：选项多起来之后靠滚动找学院很慢 -->
            <el-select
              v-model="form.college"
              placeholder="请选择"
              filterable
              :loading="optionsLoading"
            >
              <el-option v-for="c in colleges" :key="c" :label="c" :value="c" />
            </el-select>
          </el-form-item>

          <el-form-item label="年级" prop="grade">
            <el-select v-model="form.grade" placeholder="请选择" :disabled="!form.college">
              <el-option v-for="g in grades" :key="g" :label="g" :value="g" />
            </el-select>
          </el-form-item>
        </div>

        <el-form-item v-if="isStudent" label="班级" prop="className">
          <el-select
            v-model="form.className"
            placeholder="请先选择学院与年级"
            :disabled="!form.grade"
          >
            <el-option v-for="c in classNames" :key="c" :label="c" :value="c" />
          </el-select>
        </el-form-item>

        <el-form-item v-else label="邀请码" prop="inviteCode">
          <!--
            口令写在明面上，并且点一下就填进去。**不靠 placeholder 承载这条信息** ——
            placeholder 一打字就消失，演示时正好在"输了一半又清空"的那一刻卡住；
            改成输入框下面常驻一行提示，与登录页那组"点击填充演示账号"是同一套便利思路。
          -->
          <div class="register__invite-wrap">
            <el-input v-model="form.inviteCode" placeholder="请输入邀请码" clearable />
            <button type="button" class="register__invite" @click="fillInviteCode">
              演示口令：<strong>{{ DEMO_INVITE_CODE }}</strong> · 点击填入
            </button>
          </div>
        </el-form-item>

        <el-form-item label="设置密码" prop="password">
          <el-input v-model="form.password" type="password" placeholder="6~32 位" show-password />
        </el-form-item>

        <el-form-item label="确认密码" prop="confirmPassword">
          <el-input
            v-model="form.confirmPassword"
            type="password"
            placeholder="请再次输入密码"
            show-password
          />
        </el-form-item>

        <el-form-item v-if="isStudent">
          <el-checkbox v-model="form.agreePrivacy" class="register__agree">
            我已阅读并同意
            <el-link type="primary" :underline="false" @click.prevent="policyVisible = true">
              《隐私政策》与《测评知情同意书》
            </el-link>
          </el-checkbox>
        </el-form-item>

        <el-button
          type="primary"
          size="large"
          class="register__submit"
          :loading="loading"
          :disabled="!canSubmit"
          @click="onSubmit"
        >
          {{ loading ? '注册中…' : '注册并登录' }}
        </el-button>
      </el-form>

      <div class="register__foot">
        <span>已有账号？</span>
        <el-link type="primary" :underline="false" @click="router.push({ name: 'login' })">
          返回登录
        </el-link>
        <el-link
          v-if="showDemo && isStudent"
          class="register__demo"
          type="info"
          :underline="false"
          @click="fillDemo"
        >
          填充演示数据
        </el-link>
      </div>
    </div>

    <!-- 知情同意书全文 -->
    <el-dialog v-model="policyVisible" title="隐私政策与测评知情同意书" width="640px">
      <div class="policy">
        <h4>一、我们收集什么</h4>
        <p>
          为提供心理健康筛查服务，平台会收集你的手机号、姓名、学院、年级、班级，
          以及你在各心理量表上的作答结果与得分。手机号仅用于账号登录与你主动求助时的联系，
          不作为身份核验依据。
        </p>

        <h4>二、这些数据用来做什么</h4>
        <p>
          仅用于心理健康风险筛查、为你匹配心理调适资源，以及在你授权范围内
          为辅导员提供必要的关怀依据。<strong>不用于任何学业评价、奖惩或档案记录。</strong>
        </p>

        <h4>三、谁能看到什么</h4>
        <p>
          辅导员只能看到其管辖学院/年级的学生，且可见范围按风险等级分级：
          低风险仅可见总分与风险等级；中风险增加维度得分与历史趋势；
          高风险与危机状态才会展示关键条目提示，且每次查看高危详情都会写入审计日志。
        </p>
        <p>
          任何人查看你的测评详情都会留下记录，你可以向学校心理健康教育中心申请查询。
        </p>

        <h4>四、危机情况下的例外</h4>
        <p>
          当作答提示你可能存在自伤或自杀风险时，平台<strong>会立即通知你所在学院的值班辅导员</strong>。
          这是为了保护你的安全，但平台不会向任何人展示你的完整答卷。
        </p>

        <h4>五、你的权利</h4>
        <p>
          你可以随时查看自己的测评记录，可以要求更正个人信息，
          也可以向学校心理健康教育中心提出数据删除申请。
        </p>

        <h4>六、重要说明</h4>
        <p>
          本平台的筛查结果<strong>不构成医学诊断</strong>，仅作为心理健康关怀的参考依据。
          任何诊断都需要由具备资质的专业人员通过面谈作出。
        </p>
      </div>

      <template #footer>
        <el-button @click="policyVisible = false">我已阅读</el-button>
        <el-button
          type="primary"
          @click="
            () => {
              form.agreePrivacy = true
              policyVisible = false
            }
          "
        >
          同意并继续
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.register {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 40px 20px;
  background: linear-gradient(160deg, #eaf1ef 0%, #f4f7f6 42%, #f7f3ec 100%);
}

.register__card {
  width: 100%;
  max-width: 480px;
  background: var(--xy-surface);
  border-radius: var(--xy-radius-lg);
  box-shadow: var(--xy-shadow-lg);
  padding: 32px 36px 28px;
}

.register__head {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 20px;
}

.register__logo {
  flex: none;
  width: 42px;
  height: 42px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 12px;
  background: linear-gradient(135deg, #2e8b7a 0%, #4aa896 100%);
  color: #fff;
}

.register__title {
  font-size: 20px;
  font-weight: 700;
  color: var(--xy-text);
}

.register__subtitle {
  font-size: 12.5px;
  color: var(--xy-text-muted);
}

.register__roles {
  width: 100%;
  margin-bottom: 18px;
}

.register__roles :deep(.el-radio-button) {
  flex: 1;
}

.register__roles :deep(.el-radio-button__inner) {
  width: 100%;
}

.register__tip {
  margin-bottom: 20px;
  border-radius: var(--xy-radius);
}

.register__tip :deep(.el-alert__title) {
  font-size: 12.5px;
  line-height: 1.7;
}

/* 学院与年级并排：两者是同一层级的归属信息，竖排会让卡片过长 */
.register__row {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 0 12px;
}

.register__row :deep(.el-select) {
  width: 100%;
}

/* 邀请码的演示提示：常驻在输入框下面，样式上做成"可以点"的样子 */
.register__invite-wrap {
  width: 100%;
}

.register__invite {
  margin-top: 6px;
  padding: 6px 10px;
  width: 100%;
  text-align: left;
  font-size: 12px;
  color: var(--xy-text-muted);
  border: 1px dashed var(--xy-border);
  border-radius: var(--xy-radius);
  background: var(--xy-surface-2);
  cursor: pointer;
  transition: all 0.15s ease;
}

.register__invite:hover {
  border-color: var(--xy-primary-light);
  background: var(--xy-primary-lighter);
  color: var(--xy-primary-dark);
}

.register__invite strong {
  color: var(--xy-primary-dark);
  letter-spacing: 0.5px;
}

.register__agree {
  height: auto;
  align-items: flex-start;
  white-space: normal;
}

.register__agree :deep(.el-checkbox__label) {
  font-size: 13px;
  line-height: 1.7;
  white-space: normal;
}

.register__submit {
  width: 100%;
}

.register__foot {
  margin-top: 18px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  font-size: 13px;
  color: var(--xy-text-muted);
}

.register__demo {
  margin-left: auto;
  font-size: 12px;
}

.policy {
  max-height: 56vh;
  overflow-y: auto;
  padding-right: 8px;
  font-size: 13px;
  line-height: 1.85;
  color: var(--xy-text-regular);
}

.policy h4 {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--xy-text);
  margin: 16px 0 6px;
}

.policy h4:first-child {
  margin-top: 0;
}

.policy p {
  color: var(--xy-text-regular);
}
</style>
