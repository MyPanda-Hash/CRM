import { onBeforeUnmount, onMounted, ref } from 'vue'

/**
 * macOS 动态壁纸：按时间段切换 8 帧（从 Catalina.heic 原始 6016×6016 帧提取）。
 *
 * 帧与真实光线的对应（由每帧亮度与色调实测得出）：
 *   01 深夜最暗  02 紫蓝黎明  03 金色日出  04 晴朗白天
 *   05 强光下午  06 暖金日落  00 粉紫黄昏  07 暗紫入夜
 *
 * 清晰度策略（针对 5K Retina 屏）：
 *   5K 屏 CSS 视口 2560 × DPR 2 = 需要 5120 物理像素，
 *   必须提供 5120 档才不会放大模糊。
 *   按 devicePixelRatio × 视口宽自动选档，避免小屏白拉 4MB。
 *
 * 加载策略（渐进增强，首屏不空白）：
 *   LQIP 32px 模糊图几 KB 立刻铺底 → 高清图加载完淡入覆盖
 */

export const WALLPAPER_FRAMES = [
  { idx: '01', label: '深夜', from: 0, to: 5 },
  { idx: '02', label: '黎明', from: 5, to: 7 },
  { idx: '03', label: '日出', from: 7, to: 9 },
  { idx: '04', label: '白昼', from: 9, to: 13 },
  { idx: '05', label: '午后', from: 13, to: 17 },
  { idx: '06', label: '日落', from: 17, to: 19 },
  { idx: '00', label: '黄昏', from: 19, to: 21 },
  { idx: '07', label: '入夜', from: 21, to: 24 }
]

export const TIERS = [5120, 3840, 2560, 1600]

export function frameForHour(hour = new Date().getHours()) {
  const f = WALLPAPER_FRAMES.find(x => hour >= x.from && hour < x.to)
  return f || WALLPAPER_FRAMES[0]
}

export function nextFrameForHour(hour = new Date().getHours()) {
  const cur = frameForHour(hour)
  const i = WALLPAPER_FRAMES.indexOf(cur)
  return WALLPAPER_FRAMES[(i + 1) % WALLPAPER_FRAMES.length]
}

export function pickTier() {
  if (typeof window === 'undefined') return 2560
  const dpr = window.devicePixelRatio || 1
  const vw = window.innerWidth || 1440
  const need = Math.ceil(vw * dpr)
  if (need >= 4600) return 5120
  if (need >= 3400) return 3840
  if (need >= 2200) return 2560
  return 1600
}

export function frameUrl(idx, tier) {
  return `/wallpapers/frame-${idx}-${tier}.webp`
}

/**
 * 中间档：只用 ≤2560 的尺寸，保证 1MB 以内能快速出图。
 * 简单降一档不够——5120 降一档是 3840（2.4MB），还是太慢。
 */
const MID_MAP = { 5120: 2560, 3840: 2560, 2560: 1600, 1600: 1600 }

export function midTierOf(tier) {
  return MID_MAP[tier] ?? 2560
}

export function lqipUrl(idx) {
  return `/wallpapers/frame-${idx}-lqip.webp`
}

export function useDynamicWallpaper(opts = {}) {
  const checkMs = opts.checkMs ?? 60000

  const currentLqip = ref(lqipUrl(frameForHour().idx))
  const currentFull = ref('')
  const previousFull = ref('')
  const transitioning = ref(false)
  const tier = ref(pickTier())

  let timer = null
  let clearTimer = null
  let resizeTimer = null
  let currentIdx = frameForHour().idx
  const preloaded = new Set()

  function loadImage(url) {
    return new Promise((resolve, reject) => {
      const img = new Image()
      img.onload = () => resolve(url)
      img.onerror = reject
      img.src = url
    })
  }

  function preload(url) {
    if (preloaded.has(url)) return
    preloaded.add(url)
    const img = new Image()
    img.src = url
  }

  /** 换图层（带淡入） */
  function swapTo(url, animate) {
    if (url === currentFull.value) return
    if (animate && currentFull.value) {
      previousFull.value = currentFull.value
      transitioning.value = true
      clearTimeout(clearTimer)
      clearTimer = setTimeout(() => {
        previousFull.value = ''
        transitioning.value = false
      }, 1400)
    }
    currentFull.value = url
  }

  /**
   * 三级加载：LQIP 立刻 → 中档快速出图 → 目标档最终清晰。
   * 5K 屏目标档 4MB，直接等会白屏好几秒；中档只要 1MB。
   */
  async function applyFrame(idx, animate = false) {
    const tierNow = tier.value
    const fullUrl = frameUrl(idx, tierNow)
    const midUrl = frameUrl(idx, midTierOf(tierNow))

    currentLqip.value = lqipUrl(idx)

    // 首屏与切帧同样三级：先中档快速可见，再后台换目标档。
    // 目标档 4MB 经隧道要 10 秒以上，不能让用户干等。
    // 中档 1MB 约 3 秒，配合 LQIP 已经能看清构图。
    let midOk = false
    try {
      await loadImage(midUrl)
      midOk = true
    } catch { /* 中档失败就只靠 LQIP */ }

    if (currentIdx !== idx || tier.value !== tierNow) return
    if (midOk) swapTo(midUrl, animate)

    try {
      await loadImage(fullUrl)
    } catch {
      return
    }
    if (currentIdx !== idx || tier.value !== tierNow) return
    swapTo(fullUrl, false)
  }

  function update() {
    const next = frameForHour()
    if (next.idx === currentIdx) return
    currentIdx = next.idx
    applyFrame(next.idx, true)
    preload(frameUrl(nextFrameForHour().idx, midTierOf(tier.value)))
  }

  function onVisible() {
    if (document.visibilityState === 'visible') update()
  }

  function onResize() {
    const t = pickTier()
    if (t !== tier.value) {
      tier.value = t
      preloaded.clear()
      applyFrame(currentIdx)
    }
  }

  function onResizeDebounced() {
    clearTimeout(resizeTimer)
    resizeTimer = setTimeout(onResize, 400)
  }

  onMounted(() => {
    applyFrame(currentIdx)
    // 只预加载下一帧的中档：目标档 4MB 预拉会白占带宽
    preload(frameUrl(nextFrameForHour().idx, midTierOf(tier.value)))
    timer = setInterval(update, checkMs)
    document.addEventListener('visibilitychange', onVisible)
    window.addEventListener('resize', onResizeDebounced)
  })

  onBeforeUnmount(() => {
    if (timer) clearInterval(timer)
    if (clearTimer) clearTimeout(clearTimer)
    if (resizeTimer) clearTimeout(resizeTimer)
    document.removeEventListener('visibilitychange', onVisible)
    window.removeEventListener('resize', onResizeDebounced)
  })

  return { currentLqip, currentFull, previousFull, transitioning, tier }
}