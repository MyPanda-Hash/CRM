import { onBeforeUnmount, ref } from 'vue'

/**
 * 语音补充组合式函数：
 * 1) 浏览器实时语音听写（Web Speech API，zh-CN，持续识别 + 实时 interim 反馈）
 * 2) 麦克风录音片段采集（MediaRecorder，停止后返回 File 交由后端 /api/intake/transcribe 转写）
 *
 * 自动检测 HTTPS / localhost 安全上下文，避免在 HTTP 部署环境下静默失败。
 */
export function useVoiceInput() {
  const SpeechCtor = typeof window !== 'undefined'
    ? (window.SpeechRecognition || window.webkitSpeechRecognition || null)
    : null
  const isSecureContext = typeof window !== 'undefined' ? Boolean(window.isSecureContext) : false
  const speechSupported = Boolean(SpeechCtor)
  const recorderSupported = typeof navigator !== 'undefined'
    && Boolean(navigator.mediaDevices?.getUserMedia)
    && typeof window !== 'undefined'
    && typeof window.MediaRecorder !== 'undefined'

  const listening = ref(false)
  const interimText = ref('')
  const recording = ref(false)
  const recordSeconds = ref(0)

  let recognition = null
  let recorder = null
  let mediaStream = null
  let chunks = []
  let timer = null

  function startDictation(onFinalText, onError) {
    if (!speechSupported) {
      onError?.('当前浏览器不支持实时语音听写，请使用 Chrome/Edge 或直接上传录音文件')
      return false
    }
    if (!isSecureContext) {
      onError?.('实时麦克风听写需要 HTTPS 或 localhost 访问；当前为 HTTP，请改用「上传录音文件」')
      return false
    }
    stopDictation()
    try {
      const rec = new SpeechCtor()
      rec.lang = 'zh-CN'
      rec.continuous = true
      rec.interimResults = true
      rec.onstart = () => {
        listening.value = true
        interimText.value = ''
      }
      rec.onresult = (event) => {
        let interim = ''
        let finalSeg = ''
        for (let i = event.resultIndex; i < event.results.length; i++) {
          const r = event.results[i]
          const transcript = r[0]?.transcript || ''
          if (r.isFinal) finalSeg += transcript
          else interim += transcript
        }
        interimText.value = interim
        if (finalSeg.trim()) {
          onFinalText?.(finalSeg.trim())
        }
      }
      rec.onerror = (event) => {
        const code = event?.error
        if (code === 'not-allowed' || code === 'service-not-allowed') {
          onError?.('浏览器未授予麦克风权限，请在地址栏允许麦克风或改用上传录音文件')
        } else if (code === 'network') {
          onError?.('浏览器内置语音识别网络不可用，建议使用「麦克风录音转写」或上传录音文件')
        } else if (code !== 'no-speech' && code !== 'aborted') {
          onError?.('语音识别中断：' + code)
        }
        listening.value = false
        interimText.value = ''
      }
      rec.onend = () => {
        listening.value = false
        interimText.value = ''
      }
      recognition = rec
      rec.start()
      return true
    } catch (e) {
      listening.value = false
      onError?.('启动语音听写失败：' + (e?.message || '未知错误'))
      return false
    }
  }

  function stopDictation() {
    if (recognition) {
      try { recognition.stop() } catch { /* ignore */ }
      recognition = null
    }
    listening.value = false
    interimText.value = ''
  }

  async function startRecording(onError) {
    if (!recorderSupported) {
      onError?.('当前浏览器不支持麦克风录音，请直接上传录音文件')
      return false
    }
    if (!isSecureContext) {
      onError?.('浏览器麦克风录音需要 HTTPS 或 localhost 访问；当前 HTTP 环境请使用「上传录音文件」')
      return false
    }
    try {
      mediaStream = await navigator.mediaDevices.getUserMedia({ audio: true })
      const preferredMime = ['audio/webm;codecs=opus', 'audio/webm', 'audio/mp4', 'audio/ogg']
        .find((m) => MediaRecorder.isTypeSupported(m)) || ''
      recorder = preferredMime
        ? new MediaRecorder(mediaStream, { mimeType: preferredMime })
        : new MediaRecorder(mediaStream)
      chunks = []
      recorder.ondataavailable = (ev) => {
        if (ev.data && ev.data.size > 0) chunks.push(ev.data)
      }
      recorder.start(300)
      recording.value = true
      recordSeconds.value = 0
      timer = setInterval(() => { recordSeconds.value += 1 }, 1000)
      return true
    } catch (e) {
      releaseStream()
      onError?.('无法打开麦克风：' + (e?.message || '请检查权限设置'))
      return false
    }
  }

  function stopRecording() {
    return new Promise((resolve) => {
      if (!recorder || !recording.value) {
        releaseStream()
        resolve(null)
        return
      }
      const currentRecorder = recorder
      const mime = currentRecorder.mimeType || 'audio/webm'
      currentRecorder.onstop = () => {
        const blob = new Blob(chunks, { type: mime })
        const ext = mime.includes('mp4') ? 'm4a' : mime.includes('ogg') ? 'ogg' : 'webm'
        const stamp = new Date().toTimeString().slice(0, 8).replace(/:/g, '')
        const file = new File([blob], `voice-${stamp}.${ext}`, { type: mime })
        releaseStream()
        resolve(file)
      }
      try {
        currentRecorder.stop()
      } catch {
        releaseStream()
        resolve(null)
      }
    })
  }

  function releaseStream() {
    if (timer) {
      clearInterval(timer)
      timer = null
    }
    recording.value = false
    if (mediaStream) {
      mediaStream.getTracks().forEach((t) => t.stop())
      mediaStream = null
    }
    recorder = null
    chunks = []
  }

  function cleanup() {
    stopDictation()
    releaseStream()
  }

  onBeforeUnmount(cleanup)

  return {
    isSecureContext,
    speechSupported,
    recorderSupported,
    listening,
    interimText,
    recording,
    recordSeconds,
    startDictation,
    stopDictation,
    startRecording,
    stopRecording,
    cleanup
  }
}
