/**
 * 极简代码高亮：单次扫描 token，所有文本先转义再包 span。
 * 不引第三方库，避免为几十行片段加一个依赖；也不做增量，片段都在 40 行内。
 */
const KEYWORDS = new Set(`
abstract assert boolean break byte case catch char class const continue default do double else enum
extends final finally float for goto if implements import instanceof int interface long native new
package private protected public return short static strictfp super switch synchronized this throw
throws transient try void volatile while var record sealed yield
function async await export import from of in typeof undefined null true false
select from where join left right inner outer group by order having insert update delete into values
create table index on and or not as case when then end limit offset distinct union all exists
def elif lambda pass raise with yield self
`.trim().split(/\s+/))

const TOKEN = /(\/\/[^\n]*|\/\*[\s\S]*?\*\/|--[^\n]*|#[^\n]*)|("(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|`(?:\\.|[^`\\])*`)|(\b\d[\d_]*(?:\.\d+)?\b)|([A-Za-z_$][\w$]*)/g

function esc(s) {
  return String(s)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
}

export function highlightCode(code, language) {
  if (!code) return ''
  return String(code).replace(TOKEN, (m, comment, str, num, word) => {
    if (comment) return `<span class="tok-com">${esc(comment)}</span>`
    if (str) return `<span class="tok-str">${esc(str)}</span>`
    if (num) return `<span class="tok-num">${esc(num)}</span>`
    if (word && KEYWORDS.has(word)) return `<span class="tok-kw">${esc(word)}</span>`
    return esc(m)
  })
}

export const CODE_EXTS = ['java', 'kt', 'js', 'mjs', 'ts', 'tsx', 'jsx', 'vue', 'py', 'go', 'rs', 'sql', 'xml', 'yml', 'yaml', 'properties', 'css', 'scss', 'html', 'c', 'cpp', 'h', 'cs', 'php', 'rb', 'sh', 'md']

export function extOf(path) {
  if (!path) return ''
  const name = path.split('/').pop() || ''
  const dot = name.lastIndexOf('.')
  return dot >= 0 ? name.slice(dot + 1).toLowerCase() : ''
}
