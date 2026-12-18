<script setup>
/**
 * Panda Crm 品牌标识
 * 几何熊猫头：白脸 + 黑耳 + 黑眼斑 + 黑鼻，全部用圆/椭圆构成，
 * 在 24-32px 小尺寸下仍可辨识。不使用位图，避免多分辨率适配。
 */
defineProps({
  size: { type: Number, default: 28 },
  /** 深色侧栏上用 light，浅色背景上用 dark */
  tone: { type: String, default: 'light' }
})
</script>

<template>
  <svg
    :width="size"
    :height="size"
    viewBox="0 0 32 32"
    fill="none"
    xmlns="http://www.w3.org/2000/svg"
    class="panda-mark"
    aria-label="Panda Crm"
    role="img"
  >
    <!-- 品牌底色：圆角方块 -->
    <rect width="32" height="32" rx="8" :fill="tone === 'light' ? '#1677ff' : '#e6f4ff'" />

    <!-- 耳朵 -->
    <circle cx="9" cy="10" r="4" fill="white" />
    <circle cx="23" cy="10" r="4" fill="white" />

    <!-- 脸 -->
    <ellipse cx="16" cy="18" rx="9.5" ry="8.5" fill="white" />

    <!-- 眼斑 -->
    <ellipse cx="12.4" cy="17" rx="2.9" ry="3.4" fill="#001529" transform="rotate(-12 12.4 17)" />
    <ellipse cx="19.6" cy="17" rx="2.9" ry="3.4" fill="#001529" transform="rotate(12 19.6 17)" />

    <!-- 眼珠高光 -->
    <circle cx="13.1" cy="16.3" r="0.95" fill="white" />
    <circle cx="20.3" cy="16.3" r="0.95" fill="white" />

    <!-- 鼻子 -->
    <ellipse cx="16" cy="21.4" rx="1.7" ry="1.25" fill="#001529" />

    <!-- 嘴 -->
    <path d="M16 22.8 V23.9 M16 23.9 C16 25 14.8 25.4 14.2 24.9 M16 23.9 C16 25 17.2 25.4 17.8 24.9"
          stroke="#001529" stroke-width="0.9" stroke-linecap="round" />
  </svg>
</template>

<style scoped>
.panda-mark {
  display: block;
  flex: 0 0 auto;
}
</style>
