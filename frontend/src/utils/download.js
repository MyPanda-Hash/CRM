/** 浏览器侧下载与文件名解析：导出 zip/md/json 与单条 SKILL.md 都走这里。 */

export function saveBlob(blob, filename) {
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  document.body.appendChild(a)
  a.click()
  a.remove()
  setTimeout(() => URL.revokeObjectURL(url), 2000)
}

/** 优先用后端 Content-Disposition 里的文件名，取不到再按格式兜底。 */
export function filenameFromResponse(res, format) {
  const headers = (res && res.headers) || {}
  const cd = headers['content-disposition'] || headers['Content-Disposition']
  if (cd) {
    const m = /filename="?([^";]+)"?/.exec(cd)
    if (m && m[1]) return m[1]
  }
  const ext = format === 'zip' ? 'zip' : format === 'json' ? 'json' : 'md'
  return 'crm-agent-kit.' + ext
}

export function saveMarkdown(filename, text) {
  saveBlob(new Blob([text], { type: 'text/markdown;charset=utf-8' }), filename)
}
