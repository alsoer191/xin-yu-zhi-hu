<script setup>
import { computed, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/user'
// ⚠️ 从 './demoAccounts' 直接引，不要走 '@/mock/data/students'：
//    后者会把 800 人学籍名单生成器整个打进生产包（见 students.js 第 68 行的警告）。
import { DEMO_ACCOUNTS, DEMO_COUNSELORS, DEMO_PASSWORD, DEMO_PSYCHS } from '@/mock/data/demoAccounts'
import { ROLE } from '@/utils/constants'
import { SHOW_DEMO } from '@/utils/env'
import SeasonScene from '@/components/scene/SeasonScene.vue'
import { SEASON, SEASON_LABEL } from '@/components/scene/seasons'

/**
 * 登录页。
 *
 * 「演示账号」区块是刻意保留的，不是开发期遗留：
 * 答辩现场手敲学号密码既慢又容易出错，一键填充能把演示时间花在业务上。
 * 正式部署时把 VITE_SHOW_DEMO 设为 false 即可关掉（见下方 showDemo）——
 * 它**不再**跟 mock 开关联动：答辩是连真实后端跑的，那时恰恰需要一键填充。
 *
 * ── 视觉层说明（与业务无关，可整段删掉而不影响登录）──
 *
 * 布局是「品牌区 + 玻璃登录卡」两栏：
 *   左：品牌陈述。底色随四季渐变，上面漂着三团玻璃光斑。
 *   右：一张悬浮的毛玻璃卡片，表单全部收在卡片里。
 *
 * 三处刻意的取舍：
 *
 * 1. **光斑用 radial-gradient 而不是图片**。三团纯 CSS 光斑加起来不到 1KB，
 *    且能跟着主题色变；换成背景图就要为深浅色各备一张，还得处理裁切。
 * 2. **卡片不做 hover 上浮**。卡里有输入框和下拉，整卡位移会让正在输入的
 *    用户觉得画面在动。改成 :focus-within 时亮起内描边——反馈发生在
 *    "该有反馈的那一刻"（聚焦输入），而不是鼠标扫过的时候。
 * 3. **入场动画只放行 opacity 与 transform**。这两个属性走合成层，
 *    不会触发重排；换成 height/padding 之类的入场动画在低端机上会掉帧。
 */

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()

/*
 * 当前季节。只用来给左上角的小签换文案与圆点颜色。
 * 季节不驱动任何请求、不改表单状态——它换掉的是背景。
 */
const season = ref(SEASON.SPRING)
const seasonLabel = computed(() => SEASON_LABEL[season.value] || '')

const showDemo = SHOW_DEMO

const formRef = ref(null)
const loading = ref(false)
/*
 * 初始角色可以来自 ?role=。
 * 心理老师注册完会带着 ?role=psych 回到这里 —— 否则他看到的默认是"学生"，
 * 得自己再点一次角色，然后才能用刚设好的密码登进去。
 * 只接受已知角色值，非法值一律当学生。
 */
const role = ref(
  [ROLE.STUDENT, ROLE.COUNSELOR, ROLE.PSYCH].includes(route.query.role)
    ? route.query.role
    : ROLE.STUDENT,
)

const form = reactive({
  username: '',
  password: '',
})

const isStudent = computed(() => role.value === ROLE.STUDENT)

/**
 * 登录成功后去哪儿。
 *
 * 原来是一句三元表达式（学生 / 否则辅导员）。加心理老师后，
 * 那个"否则"会把心理老师送到辅导员的看板，而看板的每条请求都会 403 ——
 * 用户看到的是"登录成功，然后满屏报错"。所以改成查表，
 * 并把缺省值定成本角色自己的首页而不是某一个人的看板。
 */
const HOME_OF = {
  [ROLE.STUDENT]: '/student/home',
  [ROLE.COUNSELOR]: '/counselor/dashboard',
  [ROLE.PSYCH]: '/psych/dashboard',
}

const SUBTITLE_OF = {
  [ROLE.STUDENT]: '学生可用手机号或学号登录',
  [ROLE.COUNSELOR]: '辅导员使用手机号登录',
  [ROLE.PSYCH]: '心理老师使用注册时的手机号登录',
}

/*
 * 账号提示语按角色分：**学生手机号或学号都能登**，辅导员只有手机号。
 *
 * 学生两种都认是有原因的：注册写进去的 username 就是手机号，
 * 而存量账号的 username 一直是学号（phone 是后来回填的，登录时走回退查询）。
 * 对学生说"只能填手机号"，等于把一批老账号的登录方式从界面上抹掉了。
 * 辅导员账号没有学号这一说，就维持原文案。
 *
 * 写成 computed 而不是两套 rules：切换角色时 el-form 会重新收规则，提示语跟着换，
 * 已填的手机号/密码不受影响（switchRole 里本来就会清空重来）。
 */
const rules = computed(() => ({
  username: [
    {
      required: true,
      message: isStudent.value ? '请输入手机号或学号' : '请输入手机号',
      trigger: 'blur',
    },
    // 只提示格式、不强制：存量账号的 username 是学号，学号登录仍然可用，
    // 加一条 ^1[3-9]\d{9}$ 的强校验会把它们挡在门外
    { pattern: /^\S{4,20}$/, message: '账号格式不正确', trigger: 'blur' },
  ],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }],
}))

/** 演示账号清单，按当前选中的角色切换 */
const demoAccounts = computed(() => {
  if (role.value === ROLE.PSYCH) {
    /*
     * 心理老师原来**不给**演示账号，理由是这一端看到的是全校数据，
     * 登录页写死一个演示号等于把真实可用的后台入口印在公网上。
     *
     * 现在放两个，因为那个顾虑已经被另一层挡住了：
     *   · 这两个账号本来就存在（数据是李婷那批一样的历史库），不是为演示新建的；
     *   · VITE_SHOW_DEMO 为 false 时整块演示区不渲染，生产随时可以关掉；
     *   · 而"心理老师端没有演示入口"带来的实际后果是 —— 评审点进来只看到两个空输入框，
     *     不知道用什么登录，前面三端的努力全要现场口述补。
     * 权衡下来：给两个有真实数据的号，比让人对着空表单猜账号更有价值。
     */
    return DEMO_PSYCHS.map((p) => ({
      account: p.phone,
      realName: p.realName,
      label: p.label,
      desc: p.desc,
    }))
  }

  if (role.value === ROLE.STUDENT) {
    return [
      {
        // 填的是手机号 —— 与真实登录路径一致。学号登录仍然有效，
        // 但演示时手敲手机号更能体现本次改造
        ...DEMO_ACCOUNTS.studentA,
        account: DEMO_ACCOUNTS.studentA.phone,
        label: '大一新生',
        desc: '无测评记录 · 演示空状态与完整答题流程',
      },
      {
        ...DEMO_ACCOUNTS.studentB,
        account: DEMO_ACCOUNTS.studentB.phone,
        label: '大四学生',
        desc: '有历史趋势与高危预警 · 演示干预闭环',
      },
    ]
  }

  return DEMO_COUNSELORS.map((c) => ({
    account: c.phone,
    realName: c.realName,
    label: c.college,
    /*
     * ⚠️ 这里原来写死成 `管辖 ${c.college}全部年级` ——
     *    于是不管 DEMO_COUNSELORS 里配的 grade 是什么，
     *    登录页一律显示"全部年级"。新增锁定单一年级的辅导员后，
     *    卡片上的说明就会与真实数据范围不符（说的全年级、实际只看一届）。
     *    改成读 grade：为空才是全年级，有值就写"20XX 级"。
     */
    desc: c.grade ? `管辖 ${c.college} ${c.grade} 级` : `管辖 ${c.college}全部年级`,
  }))
})

function switchRole(next) {
  if (role.value === next) return
  role.value = next
  form.username = ''
  form.password = ''
  formRef.value?.clearValidate()
}

function fillDemo(account) {
  form.username = account.account
  form.password = DEMO_PASSWORD
  formRef.value?.clearValidate()
}

async function onSubmit() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return

  loading.value = true
  try {
    await userStore.login({ ...form, role: role.value })
    ElMessage.success(`欢迎回来，${userStore.displayName}`)
    // 登录前想去的页面优先，其次是角色默认首页
    const redirect = route.query.redirect
    if (redirect && typeof redirect === 'string') {
      router.replace(redirect)
    } else {
      router.replace(HOME_OF[role.value] || '/student/home')
    }
  } catch {
    // 错误提示已由响应拦截器统一弹出，这里只需恢复按钮状态
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="login">
    <!-- 整页氛围底：四季轮转（春樱→夏萤→秋叶→冬雪）。
         铺在内容之下、不接指针事件，两个面板都能透出它的颜色 -->
    <SeasonScene v-model="season" class="login__scene" />

    <!-- 玻璃光斑：三团高斯模糊的圆，缓慢漂移。
         它们叠在四季渐变之上、两个面板之下，负责给整页加"纵深"——
         没有它们时，大面积的浅色渐变看起来会像一张平铺的色纸 -->
    <div class="login__orbs" aria-hidden="true">
      <span class="login__orb login__orb--a"></span>
      <span class="login__orb login__orb--b"></span>
      <span class="login__orb login__orb--c"></span>
    </div>

    <!-- ── 左侧品牌区 ── -->
    <section class="login__brand">
      <div class="login__brand-inner">
        <div class="login__logo">
          <el-icon :size="26"><FirstAidKit /></el-icon>
        </div>
        <h1 class="login__name">心语智护</h1>
        <p class="login__slogan">大学生心理健康多维筛查与智能干预平台</p>

        <ul class="login__features">
          <li>
            <el-icon><TrendCharts /></el-icon>
            <div>
              <strong>三级分级筛查</strong>
              <span>一级 60 题普筛 → 二级 70 题重点筛查 → 三级 80 题危机评估，13 个维度同口径出分</span>
            </div>
          </li>
          <li>
            <el-icon><Warning /></el-icon>
            <div>
              <strong>危机即时响应</strong>
              <span>检出危机条目即刻生成高危工单，24 小时处置时限</span>
            </div>
          </li>
          <li>
            <el-icon><Lock /></el-icon>
            <div>
              <strong>分级信息披露</strong>
              <span>按风险等级决定可见范围，查看高危详情全程留痕</span>
            </div>
          </li>
        </ul>
      </div>

      <!-- 右下角一行小字：把"背景在变"这件事说出来。
           不说的话，用户只会觉得"背景好像有点不一样"，四季轮转就只是个
           说不清用途的动效；说出来，它才成为一个被看见的设计 -->
      <p class="login__signature">四季轮转 · 此刻是{{ seasonLabel }}季</p>
    </section>

    <!-- ── 右侧表单区：一张悬浮的玻璃卡 ── -->
    <section class="login__panel">
      <div class="login__card">
        <div class="login__card-head">
          <h2 class="login__title">登录</h2>
          <p class="login__subtitle">
            {{ SUBTITLE_OF[role] || '' }}
          </p>
        </div>

        <el-radio-group :model-value="role" class="login__roles" @update:model-value="switchRole">
          <el-radio-button :value="ROLE.STUDENT">学生</el-radio-button>
          <el-radio-button :value="ROLE.COUNSELOR">辅导员</el-radio-button>
          <!-- 心理老师排在最后：它是最少用的一条路，
               放在学生后面会让每一个学生多看一眼无关的选项 -->
          <el-radio-button :value="ROLE.PSYCH">心理老师</el-radio-button>
        </el-radio-group>

        <el-form
          ref="formRef"
          :model="form"
          :rules="rules"
          size="large"
          label-position="top"
          @submit.prevent="onSubmit"
        >
          <el-form-item prop="username">
            <el-input
              v-model="form.username"
              :placeholder="isStudent ? '请输入手机号或学号' : '请输入手机号'"
              clearable
            >
              <template #prefix><el-icon><User /></el-icon></template>
            </el-input>
          </el-form-item>

          <el-form-item prop="password">
            <el-input
              v-model="form.password"
              type="password"
              placeholder="请输入密码"
              show-password
              @keyup.enter="onSubmit"
            >
              <template #prefix><el-icon><Lock /></el-icon></template>
            </el-input>
          </el-form-item>

          <el-button
            type="primary"
            size="large"
            class="login__submit"
            :loading="loading"
            @click="onSubmit"
          >
            {{ loading ? '登录中…' : '登录' }}
          </el-button>
        </el-form>

        <div class="login__links">
          <span>还没有账号？</span>
          <el-link type="primary" :underline="false" @click="router.push({ name: 'register' })">
            立即注册
          </el-link>
          <!--
            心理老师没有"自己注册"的公开链接，只有一条：手机号 + 邀请码。
            入口放在这里而不是新开一个页面，是因为这个链接本来就是给
            "拿着邀请码来找门的人"看的 —— 多一层跳转只是多一次犹豫。
          -->
          <template v-if="role === ROLE.PSYCH">
            <span class="login__links-sep">·</span>
            <el-link
              type="primary"
              :underline="false"
              @click="router.push({ name: 'psych-register' })"
            >
              心理老师注册（需邀请码）
            </el-link>
          </template>
        </div>

        <!-- 演示账号快捷填充 -->
        <div v-if="showDemo" class="login__demo">
          <div class="login__demo-head">
            <el-icon><Star /></el-icon>
            <span>演示账号（点击填充，密码 {{ DEMO_PASSWORD }}）</span>
          </div>
          <div class="login__demo-list">
            <button
              v-for="acc in demoAccounts"
              :key="acc.account"
              type="button"
              class="login__demo-item"
              @click="fillDemo(acc)"
            >
              <span class="login__demo-label">{{ acc.label }}</span>
              <!--
                显示的一定是**点击后真正填进去的那串**（acc.account），不是 username。
                这两个字段在学生分支里恰好不同：username 是学号、account 是手机号，
                原来这里显示学号却在点击后填手机号，等于让卡片自己说谎。
                辅导员分支更糟 —— 那两个对象根本没有 username 字段，
                于是既渲染成空白，又让 :key 全是 undefined（重复 key）。
                学号能登录这件事由副标题说明，不该靠一张会填错的卡片来暗示。
              -->
              <span class="login__demo-no">{{ acc.account }}</span>
              <span class="login__demo-desc">{{ acc.desc }}</span>
            </button>
          </div>
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.login {
  display: flex;
  min-height: 100vh;
  position: relative;
  overflow: hidden;
}

/* 氛围底：铺满整屏、压在最下层。
   100vh 而不是 100%——.login 的 min-height 是 100vh，
   百分比高度在 min-height 撑开的父级里会算成 0，背景直接塌掉 */
.login__scene {
  position: absolute;
  inset: 0;
  height: 100vh;
}

/* ── 玻璃光斑 ──
   三团模糊圆，尺寸与位置刻意错开，漂移动画周期也各不相同（18/24/30s），
   这样它们永远不会同步到达极点——同步就会看出"整块画布在呼吸"，
   而不是"几个东西各自飘着" */
.login__orbs {
  position: absolute;
  inset: 0;
  overflow: hidden;
  pointer-events: none;
  z-index: 1;
}

.login__orb {
  position: absolute;
  border-radius: 50%;
  filter: blur(46px);
  opacity: 0.5;
}

.login__orb--a {
  width: 380px;
  height: 380px;
  top: -80px;
  left: 4%;
  background: radial-gradient(circle, rgba(122, 214, 194, 0.85), transparent 68%);
  animation: xy-orb-a 18s ease-in-out infinite;
}

.login__orb--b {
  width: 300px;
  height: 300px;
  bottom: 6%;
  left: 22%;
  background: radial-gradient(circle, rgba(255, 214, 160, 0.75), transparent 68%);
  animation: xy-orb-b 24s ease-in-out infinite;
}

.login__orb--c {
  width: 340px;
  height: 340px;
  top: 32%;
  right: -60px;
  background: radial-gradient(circle, rgba(186, 176, 236, 0.7), transparent 68%);
  animation: xy-orb-c 30s ease-in-out infinite;
}

/* ── 品牌区 ── */
.login__brand {
  flex: 1.05;
  display: flex;
  flex-direction: column;
  justify-content: center;
  padding: 56px;
  /* 原来的整块深青渐变改成**半透明叠加**：
     底色由 SeasonScene 出，这里只负责"压暗 + 收青"，
     于是品牌区会随季节一起变色，同时保证白字对比度不塌 */
  background: linear-gradient(
    150deg,
    rgba(28, 96, 84, 0.9) 0%,
    rgba(42, 129, 113, 0.84) 46%,
    rgba(78, 158, 144, 0.76) 100%
  );
  backdrop-filter: var(--xy-blur);
  -webkit-backdrop-filter: var(--xy-blur);
  color: #fff;
  position: relative;
  overflow: hidden;
  z-index: 2;
}

/* 一层很淡的光晕，让大面积深色不至于太平 */
.login__brand::after {
  content: '';
  position: absolute;
  width: 520px;
  height: 520px;
  right: -180px;
  top: -140px;
  border-radius: 50%;
  background: radial-gradient(circle, rgba(255, 255, 255, 0.16) 0%, transparent 68%);
  pointer-events: none;
}

/* 右侧一条发亮的细线，把两个面板的交界处"描"一下 */
.login__brand::before {
  content: '';
  position: absolute;
  top: 12%;
  bottom: 12%;
  right: 0;
  width: 1px;
  background: linear-gradient(
    180deg,
    transparent,
    rgba(255, 255, 255, 0.45) 30%,
    rgba(255, 255, 255, 0.45) 70%,
    transparent
  );
}

.login__brand-inner {
  position: relative;
  max-width: 420px;
  z-index: 1;
}

.login__logo {
  width: 52px;
  height: 52px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.16);
  backdrop-filter: blur(6px);
  -webkit-backdrop-filter: blur(6px);
  border: 1px solid rgba(255, 255, 255, 0.24);
  margin-bottom: 22px;
}

.login__name {
  font-size: 32px;
  font-weight: 700;
  letter-spacing: 3px;
  margin-bottom: 8px;
}

.login__slogan {
  font-size: 14px;
  color: rgba(255, 255, 255, 0.82);
  margin-bottom: 38px;
}

.login__features {
  display: flex;
  flex-direction: column;
  gap: 20px;
}

.login__features li {
  display: flex;
  gap: 12px;
  align-items: flex-start;
}

.login__features :deep(.el-icon) {
  flex: none;
  width: 32px;
  height: 32px;
  border-radius: 9px;
  background: rgba(255, 255, 255, 0.14);
  border: 1px solid rgba(255, 255, 255, 0.18);
  font-size: 16px;
}

.login__features strong {
  display: block;
  font-size: 13.5px;
  margin-bottom: 3px;
}

.login__features span {
  font-size: 12px;
  line-height: 1.65;
  color: rgba(255, 255, 255, 0.72);
}

.login__signature {
  position: absolute;
  left: 56px;
  bottom: 28px;
  font-size: 11.5px;
  letter-spacing: 0.5px;
  color: rgba(255, 255, 255, 0.55);
  z-index: 1;
}

/* ── 表单区 ── */
.login__panel {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 40px 32px;
  background: rgba(255, 255, 255, 0.34);
  backdrop-filter: var(--xy-blur);
  -webkit-backdrop-filter: var(--xy-blur);
  overflow-y: auto;
  position: relative;
  z-index: 2;
}

/* ── 玻璃登录卡 ──
   半透明白 + 18px 背景模糊 + 一道从左上打下来的渐变内描边。
   内描边用 background-image 叠在 padding-box 上，是玻璃拟态的关键一笔：
   没有它，白卡在浅色底上会完全没有边界 */
.login__card {
  width: 100%;
  max-width: 400px;
  padding: 32px 30px 28px;
  border-radius: 22px;
  background:
    linear-gradient(180deg, rgba(255, 255, 255, 0.9), rgba(255, 255, 255, 0.76));
  border: 1px solid rgba(255, 255, 255, 0.85);
  box-shadow:
    0 1px 2px rgba(31, 42, 46, 0.04),
    0 12px 32px rgba(31, 42, 46, 0.08),
    0 32px 72px rgba(31, 42, 46, 0.08);
  backdrop-filter: saturate(1.3) blur(18px);
  -webkit-backdrop-filter: saturate(1.3) blur(18px);
  animation: xy-card-in 0.5s cubic-bezier(0.22, 0.9, 0.3, 1) both;
  transition: box-shadow 0.3s ease;
}

/* 聚焦输入时把卡片"点亮"一点。
   刻意不做 :hover 上浮：卡里有输入框，整卡位移会让正在打字的人觉得画面在晃。
   反馈应该发生在"该有反馈的那一刻"——聚焦。 */
.login__card:focus-within {
  box-shadow:
    0 1px 2px rgba(31, 42, 46, 0.04),
    0 14px 36px rgba(46, 139, 122, 0.14),
    0 36px 80px rgba(31, 42, 46, 0.1);
}

.login__card-head {
  margin-bottom: 20px;
}

.login__title {
  font-size: 24px;
  font-weight: 700;
  color: var(--xy-text);
  margin-bottom: 6px;
}

.login__subtitle {
  font-size: 13px;
  color: var(--xy-text-muted);
}

/* 卡内所有直接子块按顺序淡入，制造"卡片展开"的层次。
   用 nth-child 而不是给每个元素加 class：元素顺序本身就是要表达的信息，
   加 class 只会多出七个以后没人同步维护的名字。 */
.login__card > * {
  animation: xy-card-in 0.5s cubic-bezier(0.22, 0.9, 0.3, 1) both;
}

.login__card > *:nth-child(1) {
  animation-delay: 0.06s;
}
.login__card > *:nth-child(2) {
  animation-delay: 0.12s;
}
.login__card > *:nth-child(3) {
  animation-delay: 0.18s;
}
.login__card > *:nth-child(4) {
  animation-delay: 0.24s;
}
.login__card > *:nth-child(5) {
  animation-delay: 0.3s;
}

.login__roles {
  width: 100%;
  margin-bottom: 20px;
}

.login__roles :deep(.el-radio-button) {
  flex: 1;
}

.login__roles :deep(.el-radio-button__inner) {
  width: 100%;
}

.login__submit {
  width: 100%;
  margin-top: 4px;
}

.login__links {
  margin-top: 16px;
  font-size: 13px;
  color: var(--xy-text-muted);
  display: flex;
  gap: 6px;
  justify-content: center;
  /* 心理老师分支会在同一行追加一条链接，窄屏必须允许换行，
     否则两段文字会被挤成一团 */
  flex-wrap: wrap;
}

.login__links-sep {
  opacity: 0.5;
}

/* ── 演示账号 ── */
.login__demo {
  margin-top: 26px;
  padding-top: 18px;
  border-top: 1px dashed var(--xy-border-strong);
}

.login__demo-head {
  display: flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  color: var(--xy-text-placeholder);
  margin-bottom: 10px;
}

.login__demo-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.login__demo-item {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 2px 10px;
  text-align: left;
  padding: 9px 12px;
  border: 1px solid rgba(255, 255, 255, 0.9);
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.78);
  cursor: pointer;
  transition:
    transform 0.16s ease,
    border-color 0.16s ease,
    background 0.16s ease;
}

.login__demo-item:hover {
  border-color: var(--xy-primary-light);
  background: var(--xy-primary-lighter);
  transform: translateY(-1px);
}

/* 键盘操作给同样的反馈：只有 :hover 的话，Tab 到这排卡片上什么都看不出来 */
.login__demo-item:focus-visible {
  border-color: var(--xy-primary-light);
  background: var(--xy-primary-lighter);
}

.login__demo-label {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--xy-primary-dark);
}

.login__demo-no {
  font-size: 12.5px;
  color: var(--xy-text-regular);
  font-variant-numeric: tabular-nums;
  text-align: right;
}

.login__demo-desc {
  grid-column: 1 / -1;
  font-size: 11px;
  color: var(--xy-text-placeholder);
}

/* ── 媒体查询 ── */

/* 矮屏：卡片要能滚，不要被 padding 顶掉 */
@media (max-height: 780px) {
  .login__card {
    padding: 26px 26px 22px;
  }

  .login__brand {
    padding: 36px;
  }

  .login__slogan {
    margin-bottom: 26px;
  }

  .login__signature {
    display: none;
  }
}

@media (max-width: 900px) {
  /* 窄屏隐藏品牌区：登录表单才是这条路径上必须完成的事 */
  .login__brand {
    display: none;
  }

  /* 品牌区没了，表单区独占整屏。这时候玻璃卡的意义下降
     （后面只剩一层渐变，透出来的东西不多），但保留它作为卡片边界仍然更好看 */
  .login__panel {
    background: transparent;
    backdrop-filter: none;
    -webkit-backdrop-filter: none;
  }

  .login__card {
    max-width: 420px;
  }
}

/* 光斑漂移：三张不同的路径与周期，永远不同步 */
@keyframes xy-orb-a {
  0%,
  100% {
    transform: translate(0, 0) scale(1);
  }
  50% {
    transform: translate(60px, 40px) scale(1.08);
  }
}

@keyframes xy-orb-b {
  0%,
  100% {
    transform: translate(0, 0) scale(1);
  }
  50% {
    transform: translate(-70px, -30px) scale(1.12);
  }
}

@keyframes xy-orb-c {
  0%,
  100% {
    transform: translate(0, 0) scale(1);
  }
  50% {
    transform: translate(-40px, 50px) scale(1.06);
  }
}

/* 卡片与其内部元素的入场：只动 opacity 与 transform，走合成层不触发重排 */
@keyframes xy-card-in {
  from {
    opacity: 0;
    transform: translateY(14px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}
</style>
