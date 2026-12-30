// 다운로드 페이지(/download)가 쓰는 데스크톱 설치 파일을 화면 서버에서 바로 내려 줘요.
// 설치 파일은 `8_데스크톱 설치 파일 만들기.bat` 이 desktop/dist 에 만들어요 (git 에는 올라가지 않아요).
//   GET /downloads/latest.json          → { version, files: [{ kind, name, size, url }] }  (없으면 files 가 빈 배열)
//   GET /downloads/Orbit-0.1.0-setup.exe → 설치 파일 그대로
// 개발 서버(npm run dev)와 vite preview 에서 동작해요. 도커(nginx) 배포는 desktop/dist 를 /downloads 로 걸어 주면 같은 주소가 돼요.
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const DIST = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../desktop/dist')
// 이 모양의 파일 이름만 내려 줘요 (다른 파일·상위 폴더는 못 열어요)
const FILE_RE = /^Orbit-(\d+\.\d+\.\d+)-(setup|portable)\.exe$/
// 자동 업데이트(electron-updater)가 읽는 파일도 내려 줘요 (frontend/nginx.conf 와 같아요)
const UPDATE_RE = /^(latest\.yml|Orbit-\d+\.\d+\.\d+-setup\.exe\.blockmap)$/

function compareVersion(a, b) {
  const pa = a.split('.').map(Number)
  const pb = b.split('.').map(Number)
  for (let i = 0; i < 3; i++) if (pa[i] !== pb[i]) return pa[i] - pb[i]
  return 0
}

function readLatest() {
  let names = []
  try {
    names = fs.readdirSync(DIST)
  } catch {
    return { version: null, files: [] }
  }
  const found = names.map((n) => n.match(FILE_RE)).filter(Boolean)
  if (found.length === 0) return { version: null, files: [] }
  const version = found.map((m) => m[1]).sort(compareVersion).at(-1)
  const files = found
    .filter((m) => m[1] === version)
    .map((m) => {
      const stat = fs.statSync(path.join(DIST, m[0]))
      return { kind: m[2], name: m[0], size: stat.size, builtAt: stat.mtime.toISOString(), url: `/downloads/${m[0]}` }
    })
    .sort((a, b) => (a.kind === 'setup' ? 0 : 1) - (b.kind === 'setup' ? 0 : 1)) // 설치 파일이 먼저
  return { version, files }
}

function handler(req, res, next) {
  const url = (req.url || '').split('?')[0]
  if (!url.startsWith('/downloads/')) return next()
  if (req.method !== 'GET' && req.method !== 'HEAD') return next()

  if (url === '/downloads/latest.json') {
    res.setHeader('Content-Type', 'application/json; charset=utf-8')
    res.setHeader('Cache-Control', 'no-cache')
    res.end(JSON.stringify(readLatest()))
    return
  }

  const name = decodeURIComponent(url.slice('/downloads/'.length))
  if (!FILE_RE.test(name) && !UPDATE_RE.test(name)) {
    res.statusCode = 404
    res.end('Not found')
    return
  }
  const file = path.join(DIST, name)
  fs.stat(file, (err, stat) => {
    if (err || !stat.isFile()) {
      res.statusCode = 404
      res.end('Not found')
      return
    }
    const yml = name === 'latest.yml'
    res.setHeader('Content-Type', yml ? 'text/yaml; charset=utf-8' : name.endsWith('.exe') ? 'application/vnd.microsoft.portable-executable' : 'application/octet-stream')
    res.setHeader('Content-Length', stat.size)
    if (yml) res.setHeader('Cache-Control', 'no-cache')
    else res.setHeader('Content-Disposition', `attachment; filename="${name}"`)
    res.setHeader('X-Content-Type-Options', 'nosniff')
    if (req.method === 'HEAD') return res.end()
    fs.createReadStream(file).pipe(res)
  })
}

export default function desktopDownloads() {
  return {
    name: 'orbit-desktop-downloads',
    configureServer(server) {
      server.middlewares.use(handler)
    },
    configurePreviewServer(server) {
      server.middlewares.use(handler)
    },
  }
}
