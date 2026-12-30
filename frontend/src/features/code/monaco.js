// 편집기(Monaco)를 인터넷 CDN 대신 우리 빌드에 넣어서 써요 (학교·사내망에서도 동작)
import * as monaco from 'monaco-editor'
import EditorWorker from 'monaco-editor/esm/vs/editor/editor.worker?worker'
import JsonWorker from 'monaco-editor/esm/vs/language/json/json.worker?worker'
import CssWorker from 'monaco-editor/esm/vs/language/css/css.worker?worker'
import HtmlWorker from 'monaco-editor/esm/vs/language/html/html.worker?worker'
import TsWorker from 'monaco-editor/esm/vs/language/typescript/ts.worker?worker'

self.MonacoEnvironment = {
  getWorker(_, label) {
    if (label === 'json') return new JsonWorker()
    if (label === 'css' || label === 'scss' || label === 'less') return new CssWorker()
    if (label === 'html' || label === 'handlebars' || label === 'razor') return new HtmlWorker()
    if (label === 'typescript' || label === 'javascript') return new TsWorker()
    return new EditorWorker()
  },
}

// 여러 사람이 고치는 코드라 빨간 줄(타입 오류)은 끄고 문법 검사만 해요
const ts = monaco.languages.typescript
if (ts) {
  ts.typescriptDefaults.setDiagnosticsOptions({ noSemanticValidation: true, noSyntaxValidation: false })
  ts.javascriptDefaults.setDiagnosticsOptions({ noSemanticValidation: true, noSyntaxValidation: false })
  ts.typescriptDefaults.setCompilerOptions({ jsx: ts.JsxEmit.React, allowNonTsExtensions: true, allowJs: true })
  ts.javascriptDefaults.setCompilerOptions({ jsx: ts.JsxEmit.React, allowNonTsExtensions: true, allowJs: true })
}

const LANG = {
  js: 'javascript', jsx: 'javascript', mjs: 'javascript', cjs: 'javascript', ts: 'typescript', tsx: 'typescript',
  java: 'java', kt: 'kotlin', py: 'python', rb: 'ruby', go: 'go', rs: 'rust', c: 'c', h: 'c', cpp: 'cpp',
  cs: 'csharp', php: 'php', swift: 'swift', dart: 'dart', sql: 'sql', json: 'json', css: 'css', scss: 'scss',
  less: 'less', html: 'html', htm: 'html', xml: 'xml', vue: 'html', md: 'markdown', yml: 'yaml', yaml: 'yaml',
  sh: 'shell', bat: 'bat', cmd: 'bat', ps1: 'powershell', properties: 'ini', ini: 'ini', toml: 'ini',
  dockerfile: 'dockerfile', graphql: 'graphql', lua: 'lua', r: 'r', scala: 'scala',
}

/** 파일 이름으로 언어 고르기 */
export function languageOf(path) {
  const name = path.split('/').pop().toLowerCase()
  if (name === 'dockerfile') return 'dockerfile'
  const ext = name.includes('.') ? name.split('.').pop() : ''
  return LANG[ext] || 'plaintext'
}

// Orbit 라이트·옵시디언 다크 테마 등록
monaco.editor.defineTheme('orbit-light', {
  base: 'vs',
  inherit: true,
  rules: [],
  colors: {
    'editor.background': '#ffffff',
    'editorGutter.background': '#ffffff',
    'editor.lineHighlightBackground': '#f8f9fb',
    'editor.selectionBackground': '#3182f626',
  },
})

monaco.editor.defineTheme('orbit-dark', {
  base: 'vs-dark',
  inherit: true,
  rules: [],
  colors: {
    'editor.background': '#202027',
    'editorGutter.background': '#202027',
    'editor.lineHighlightBackground': '#272832',
    'editor.selectionBackground': '#3182f63d',
    'editorLineNumber.foreground': '#6b7684',
    'editorLineNumber.activeForeground': '#b0b8c1',
  },
})

export { monaco }
