// vite preview 에서도 배포(nginx)와 같게: 소개 주소는 미리 그린 dist/<주소>/index.html, 그 밖의 앱 주소는 dist/app.html.
// (개발 서버 npm run dev 는 그대로 index.html 하나로 그려요)
import fs from 'node:fs'
import path from 'node:path'

export default function siteFallback() {
  let outDir
  return {
    name: 'orbit-site-fallback',
    configResolved(config) {
      outDir = path.resolve(config.root, config.build.outDir)
    },
    configurePreviewServer(server) {
      server.middlewares.use((req, _res, next) => {
        if (req.method !== 'GET' && req.method !== 'HEAD') return next()
        const url = new URL(req.url, 'http://x')
        const p = decodeURIComponent(url.pathname)
        if (p.startsWith('/api') || p.startsWith('/downloads') || path.extname(p)) return next()
        const pre = p === '/' ? null : path.join(outDir, p.replace(/\/+$/, ''), 'index.html')
        if (pre && pre.startsWith(outDir + path.sep) && fs.existsSync(pre)) {
          req.url = `${p.replace(/\/+$/, '')}/index.html${url.search}`
        } else if (p !== '/' && fs.existsSync(path.join(outDir, 'app.html'))) {
          req.url = `/app.html${url.search}`
        }
        next()
      })
    },
  }
}
