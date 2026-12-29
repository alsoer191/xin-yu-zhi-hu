<script setup>
/**
 * 老师端「AI 管理」页。
 *
 * 三个标签页，各自回答不同类型的问题：
 * <ul>
 *   <li><b>总助手</b>：问一句话，系统自己判断该查统计还是该看某个学生
 *       （用户 2026-11-16：「做一个总智能体助手配合服务」）。适合"突然想起一个问题"；</li>
 *   <li><b>心理知识</b>：学生不算高危，只是低落 / 失恋 / 挂科，该怎么开口、哪句别说
 *       （用户 2026-11-19：「主要是传播相关心理知识，方便辅导员对于不是高危险学生的安抚」）。
 *       它不查任何学生数据，所以和上面两条不是同一条路；</li>
 *   <li><b>个案会诊</b>：原来的 {@link AiCounselPanel}，挑一个学生把材料翻透。
 *       适合"坐下来把这个人看一遍"，能重复生成、能带关注点。</li>
 * </ul>
 *
 * <p>三个标签页共用同一套 DeepSeek 凭据，但提示词与数据范围完全不同 ——
 * 总助手内部转发给数据助手与会诊时，<b>各自的范围校验仍然生效</b>，
 * 所以从哪进去都不会越权；心理知识那条则根本碰不到学生数据。
 */
import { ref } from 'vue'
import AiCounselPanel from '@/views/shared/AiCounselPanel.vue'
import KnowledgeAssistant from '@/views/shared/KnowledgeAssistant.vue'
import StaffAssistant from '@/views/shared/StaffAssistant.vue'

const tab = ref('assistant')
</script>

<template>
  <div class="aipage">
    <el-tabs v-model="tab" class="aipage__tabs">
      <el-tab-pane label="总助手" name="assistant">
        <div class="aipage__pane xy-card">
          <StaffAssistant />
        </div>
      </el-tab-pane>
      <el-tab-pane label="心理知识" name="knowledge">
        <div class="aipage__pane xy-card">
          <KnowledgeAssistant />
        </div>
      </el-tab-pane>
      <el-tab-pane label="个案会诊" name="counsel">
        <AiCounselPanel />
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<style scoped>
.aipage {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.aipage__tabs :deep(.el-tabs__header) {
  margin-bottom: 14px;
}

.aipage__pane {
  display: flex;
  flex-direction: column;
  height: calc(100vh - 250px);
  min-height: 460px;
}
</style>