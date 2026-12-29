<script setup>
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { getProfile } from '@/api/student'
import { formatDateTime } from '@/utils/format'

/**
 * 个人中心。
 *
 * 这里只做"我是谁、我测过几次、下一步去哪"三件事。
 * 曾经挂过一个「重置演示数据」按钮，后来去掉了：学生端不该出现能抹掉自己记录的东西，
 * 哪怕它只在演示模式下可见 —— 演示模式一旦被打开，这个按钮就是一颗误触的地雷。
 */

const router = useRouter()

const loading = ref(true)
const profile = ref(null)

async function load() {
  loading.value = true
  try {
    profile.value = await getProfile()
  } catch {
    profile.value = null
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="xy-page">
    <h1 class="xy-page-title">个人中心</h1>
    <p class="xy-page-desc">你的基本信息与平台使用情况。</p>

    <el-skeleton v-if="loading" :rows="5" animated class="xy-card" />

    <template v-else-if="profile">
      <div class="profile__card xy-card">
        <div class="profile__head">
          <el-avatar :size="56" class="profile__avatar">
            {{ (profile.userInfo?.realName || '?').slice(0, 1) }}
          </el-avatar>
          <div>
            <h2 class="profile__name">{{ profile.userInfo?.realName }}</h2>
            <!--
              ⚠️ 这里原先显示的是 userInfo.studentNo —— 但**后端的 UserInfoVO 从来没有这个字段**
              （学号是凭证列 username 的值，而且新注册的学生根本没有学号）。
              也就是说：mock 模式下它显示得出来，接上真实后端就是一片空白。
              现在一律显示手机号（它就是登录标识），学号只在有值时额外显示一行。
            -->
            <p class="profile__sub">
              {{ profile.userInfo?.phone || profile.userInfo?.studentNo }} ·
              {{ profile.userInfo?.college }}
            </p>
          </div>
        </div>

        <el-descriptions :column="2" border class="profile__desc">
          <el-descriptions-item label="登录手机号">
            {{ profile.userInfo?.phone || '—' }}
          </el-descriptions-item>
          <!-- 学号只有老账号（用学号登录的那批）才有，自助注册的学生压根没有 -->
          <el-descriptions-item v-if="profile.userInfo?.studentNo" label="学号">
            {{ profile.userInfo?.studentNo }}
          </el-descriptions-item>
          <el-descriptions-item label="姓名">
            {{ profile.userInfo?.realName }}
          </el-descriptions-item>
          <el-descriptions-item label="学院">
            {{ profile.userInfo?.college }}
          </el-descriptions-item>
          <el-descriptions-item label="专业">
            {{ profile.userInfo?.major || '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="年级">
            {{ profile.userInfo?.grade }} 级
          </el-descriptions-item>
          <el-descriptions-item label="班级">
            {{ profile.userInfo?.className }}
          </el-descriptions-item>
        </el-descriptions>
      </div>

      <div class="profile__stats">
        <div class="profile__stat">
          <span class="profile__stat-value">{{ profile.assessmentCount || 0 }}</span>
          <span class="profile__stat-label">累计测评次数</span>
        </div>
        <div class="profile__stat">
          <span class="profile__stat-value profile__stat-value--sm">
            {{ profile.lastAssessmentTime ? formatDateTime(profile.lastAssessmentTime) : '—' }}
          </span>
          <span class="profile__stat-label">最近一次测评</span>
        </div>
      </div>

      <div class="profile__actions xy-card">
        <div class="profile__actions-text">
          <strong>测评记录</strong>
          <p>查看历史报告，或开始一次新的测评。</p>
        </div>
        <div class="xy-flex xy-gap-sm">
          <el-button @click="router.push({ name: 'student-history' })">查看记录</el-button>
          <el-button type="primary" @click="router.push({ name: 'student-assessment' })">
            开始测评
          </el-button>
        </div>
      </div>
    </template>

    <div v-else class="xy-card">
      <el-empty description="个人信息加载失败" />
    </div>
  </div>
</template>

<style scoped>
.profile__card {
  margin-bottom: 16px;
}

.profile__head {
  display: flex;
  align-items: center;
  gap: 16px;
  padding-bottom: 20px;
  margin-bottom: 20px;
  border-bottom: 1px solid var(--xy-border);
}

.profile__avatar {
  background: var(--xy-primary);
  color: #fff;
  font-size: 22px;
  flex: none;
}

.profile__name {
  font-size: 19px;
  font-weight: 700;
  color: var(--xy-text);
  margin-bottom: 4px;
}

.profile__sub {
  font-size: 13px;
  color: var(--xy-text-muted);
}

.profile__stats {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: 16px;
  margin-bottom: 16px;
}

.profile__stat {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 20px 22px;
  background: var(--xy-surface);
  border-radius: var(--xy-radius);
  box-shadow: var(--xy-shadow-sm);
}

.profile__stat-value {
  font-size: 28px;
  font-weight: 700;
  color: var(--xy-primary);
  line-height: 1.1;
  font-variant-numeric: tabular-nums;
}

.profile__stat-value--sm {
  font-size: 16px;
  color: var(--xy-text);
}

.profile__stat-label {
  font-size: 12.5px;
  color: var(--xy-text-muted);
}

.profile__actions,
.profile__actions-text strong {
  display: block;
  font-size: 14px;
  color: var(--xy-text);
  margin-bottom: 4px;
}

.profile__actions-text p {
  font-size: 12.5px;
  line-height: 1.75;
  color: var(--xy-text-muted);
  max-width: 560px;
}

@media (max-width: 720px) {
  .profile__actions {
    flex-direction: column;
    align-items: stretch;
  }
}
</style>
