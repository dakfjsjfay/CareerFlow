<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'

/**
 * LOCAL_MOCK 本地模拟招聘岗位页（公开页面，不接后端）。
 * 仅用于演示 RPA 自动填写 / 上传简历的完整链路，页面上的成功提示只代表「模拟平台已接收」，
 * 真实投递记录由后端在用户确认后写入系统，不代表任何真实招聘平台投递成功。
 *
 * Playwright 依赖 data-mock-* 属性定位元素，禁止改成样式类名选择器。
 */
const route = useRoute()

const jobId = computed(() => String(route.params.id ?? '1'))

const job = computed(() => ({
  position: jobId.value === '1' ? '前端开发工程师（校招）' : `模拟岗位 #${jobId.value}`,
  salary: '18-28K · 14薪',
  city: '上海 · 浦东新区',
  company: '云帆科技（模拟企业）',
  companySize: '500-999人 · 互联网',
  experience: '应届生 / 1年以内',
  education: '本科及以上',
  tags: ['Vue3', 'TypeScript', 'Vite', 'Element Plus', '可视化'],
  highlights: ['五险一金足额缴纳', '弹性工作', '导师制培养', '年度调薪'],
  description: [
    '负责公司核心业务系统的前端开发，参与需求评审、方案设计与代码实现；',
    '与产品、后端、设计协作，持续打磨页面交互细节与性能表现；',
    '参与前端工程化建设，沉淀可复用组件与规范，提升团队研发效率。',
  ],
  requirements: [
    '熟悉 HTML / CSS / JavaScript，掌握 Vue3 或 React 任一框架；',
    '理解组件化与状态管理，对交互与视觉还原有要求；',
    '具备良好的沟通能力与自驱力，能主动推动问题闭环。',
  ],
}))

const message = ref('')
const fileName = ref('')
const errorText = ref('')
const submitted = ref(false)

function onFileChange(event: Event): void {
  const input = event.target as HTMLInputElement
  const file = input.files && input.files[0] ? input.files[0] : null
  fileName.value = file ? file.name : ''
  errorText.value = ''
}

function onSubmit(): void {
  errorText.value = ''
  if (!message.value.trim()) {
    errorText.value = '请先填写投递话术'
    return
  }
  if (!fileName.value) {
    errorText.value = '请先上传简历附件'
    return
  }
  submitted.value = true
}

function onReset(): void {
  submitted.value = false
  errorText.value = ''
  message.value = ''
  fileName.value = ''
}
</script>

<template>
  <div class="mock-page" data-mock-page="job-detail">
    <header class="mock-banner">
      <span class="banner-badge">LOCAL MOCK</span>
      <span>LOCAL MOCK｜本地模拟招聘环境</span>
      <span class="banner-hint">仅用于本地演示，不代表任何真实招聘平台</span>
    </header>

    <nav class="mock-crumb">
      <span>模拟招聘</span>
      <span class="crumb-sep">/</span>
      <span>社会招聘</span>
      <span class="crumb-sep">/</span>
      <span class="crumb-current">{{ job.position }}</span>
    </nav>

    <main class="mock-main">
      <section class="job-column">
        <div class="job-header">
          <div class="job-title-row">
            <h1 data-mock-position>{{ job.position }}</h1>
            <span class="job-salary" data-mock-salary>{{ job.salary }}</span>
          </div>
          <ul class="job-meta">
            <li data-mock-city>{{ job.city }}</li>
            <li>{{ job.experience }}</li>
            <li>{{ job.education }}</li>
          </ul>
          <div class="job-tags">
            <span v-for="tag in job.tags" :key="tag" class="tag">{{ tag }}</span>
          </div>
          <div class="job-highlights">
            <span v-for="item in job.highlights" :key="item" class="highlight">{{ item }}</span>
          </div>
        </div>

        <div class="job-section">
          <h2>岗位职责</h2>
          <p v-for="line in job.description" :key="line">{{ line }}</p>
        </div>
        <div class="job-section">
          <h2>任职要求</h2>
          <p v-for="line in job.requirements" :key="line">{{ line }}</p>
        </div>

        <div class="company-card">
          <div>
            <h3 data-mock-company>{{ job.company }}</h3>
            <p>{{ job.companySize }}</p>
          </div>
          <span class="company-tip">模拟企业信息，不指向任何真实公司</span>
        </div>
      </section>

      <aside class="apply-column">
        <div class="apply-card">
          <h2>投递简历</h2>
          <label class="field-label" for="mock-message">投递话术</label>
          <textarea
            id="mock-message"
            v-model="message"
            class="mock-textarea"
            data-mock-message
            rows="6"
            placeholder="自动化流程会在此填入基于你已确认档案生成的话术"
          ></textarea>

          <label class="field-label">简历附件（PDF）</label>
          <label class="upload-zone" :class="{ filled: !!fileName }">
            <input
              type="file"
              accept="application/pdf"
              class="file-input"
              data-mock-resume
              @change="onFileChange"
            />
            <span v-if="!fileName" class="upload-hint">点击选择简历文件，或由自动化流程自动上传</span>
            <span v-else class="upload-name" data-mock-file>{{ fileName }}</span>
          </label>

          <p v-if="errorText" class="error-text" data-mock-error>{{ errorText }}</p>

          <button type="button" class="submit-button" data-mock-submit @click="onSubmit">
            确认投递
          </button>
          <p class="submit-tip">该按钮由自动化流程在用户确认后点击</p>
        </div>

        <div v-if="submitted" class="success-card" data-mock-success>
          <h3>投递成功</h3>
          <p>模拟平台已收到你的投递，系统将据此写入投递记录。</p>
          <p class="success-note">这是本地模拟环境的成功提示，不代表真实招聘平台投递结果。</p>
          <button type="button" class="reset-button" @click="onReset">重新演示</button>
        </div>
      </aside>
    </main>
  </div>
</template>

<style scoped>
.mock-page {
  min-height: 100vh;
  padding: 0 0 48px;
  background: #f4f6fa;
  color: #1f2937;
  font-family: 'PingFang SC', 'Microsoft YaHei', Arial, sans-serif;
}

.mock-banner {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 32px;
  background: #111827;
  color: #f9fafb;
  font-size: 14px;
  letter-spacing: 0.4px;
}

.banner-badge {
  padding: 2px 10px;
  border-radius: 999px;
  background: #f59e0b;
  color: #1f2937;
  font-weight: 700;
  font-size: 12px;
}

.banner-hint {
  margin-left: auto;
  color: #9ca3af;
  font-size: 12px;
}

.mock-crumb {
  display: flex;
  gap: 8px;
  padding: 16px 32px 0;
  color: #6b7280;
  font-size: 13px;
}

.crumb-sep {
  color: #d1d5db;
}

.crumb-current {
  color: #2563eb;
}

.mock-main {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 380px;
  gap: 24px;
  padding: 16px 32px 0;
  align-items: start;
}

.job-header,
.job-section,
.company-card,
.apply-card,
.success-card {
  background: #fff;
  border-radius: 12px;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.08);
}

.job-header {
  padding: 28px 32px;
}

.job-title-row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 16px;
}

.job-title-row h1 {
  margin: 0;
  font-size: 26px;
  font-weight: 700;
}

.job-salary {
  color: #ef4444;
  font-size: 20px;
  font-weight: 600;
}

.job-meta {
  display: flex;
  gap: 18px;
  margin: 16px 0 0;
  padding: 0;
  list-style: none;
  color: #4b5563;
  font-size: 14px;
}

.job-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 18px;
}

.tag {
  padding: 4px 10px;
  border-radius: 6px;
  background: #eff6ff;
  color: #1d4ed8;
  font-size: 12px;
}

.job-highlights {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 16px;
}

.highlight {
  padding: 4px 10px;
  border-radius: 6px;
  background: #f0fdf4;
  color: #15803d;
  font-size: 12px;
}

.job-section {
  margin-top: 16px;
  padding: 24px 32px;
}

.job-section h2 {
  margin: 0 0 12px;
  font-size: 17px;
}

.job-section p {
  margin: 6px 0;
  color: #374151;
  font-size: 14px;
  line-height: 1.8;
}

.company-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  margin-top: 16px;
  padding: 22px 32px;
}

.company-card h3 {
  margin: 0 0 6px;
  font-size: 16px;
}

.company-card p {
  margin: 0;
  color: #6b7280;
  font-size: 13px;
}

.company-tip {
  color: #9ca3af;
  font-size: 12px;
}

.apply-column {
  position: sticky;
  top: 24px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.apply-card {
  padding: 24px;
}

.apply-card h2 {
  margin: 0 0 16px;
  font-size: 17px;
}

.field-label {
  display: block;
  margin: 14px 0 8px;
  color: #374151;
  font-size: 13px;
  font-weight: 600;
}

.mock-textarea {
  width: 100%;
  padding: 10px 12px;
  border: 1px solid #d1d5db;
  border-radius: 8px;
  font-size: 13px;
  line-height: 1.7;
  resize: vertical;
  box-sizing: border-box;
}

.mock-textarea:focus {
  outline: none;
  border-color: #2563eb;
  box-shadow: 0 0 0 3px rgba(37, 99, 235, 0.12);
}

.upload-zone {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 92px;
  padding: 12px;
  border: 1px dashed #cbd5f5;
  border-radius: 10px;
  background: #f8fafc;
  color: #64748b;
  font-size: 13px;
  text-align: center;
  cursor: pointer;
}

.upload-zone.filled {
  border-style: solid;
  border-color: #22c55e;
  background: #f0fdf4;
  color: #15803d;
}

.file-input {
  position: absolute;
  inset: 0;
  opacity: 0;
  cursor: pointer;
}

.upload-name {
  font-weight: 600;
}

.error-text {
  margin: 12px 0 0;
  color: #dc2626;
  font-size: 13px;
}

.submit-button {
  width: 100%;
  margin-top: 18px;
  padding: 12px;
  border: none;
  border-radius: 10px;
  background: #2563eb;
  color: #fff;
  font-size: 15px;
  font-weight: 600;
  cursor: pointer;
}

.submit-button:hover {
  background: #1d4ed8;
}

.submit-tip {
  margin: 10px 0 0;
  color: #9ca3af;
  font-size: 12px;
  text-align: center;
}

.success-card {
  padding: 22px 24px;
  border: 1px solid #bbf7d0;
  background: #f0fdf4;
}

.success-card h3 {
  margin: 0 0 8px;
  color: #15803d;
  font-size: 17px;
}

.success-card p {
  margin: 4px 0;
  color: #166534;
  font-size: 13px;
  line-height: 1.7;
}

.success-note {
  color: #4d7c0f !important;
  font-size: 12px !important;
}

.reset-button {
  margin-top: 12px;
  padding: 6px 14px;
  border: 1px solid #86efac;
  border-radius: 8px;
  background: #fff;
  color: #15803d;
  font-size: 13px;
  cursor: pointer;
}

@media (max-width: 1080px) {
  .mock-main {
    grid-template-columns: minmax(0, 1fr);
  }

  .apply-column {
    position: static;
  }
}
</style>