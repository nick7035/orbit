// 개발 서버와 vite preview 에서도 배포(nginx)와 같게: /community/... 는 community/index.html 로.
// 빌드할 때는 community/theme.js 를 dist/community/theme.js 로 그대로 내보내요
// (type="module" 이 아닌 스크립트는 Vite 가 묶지 않고, 모듈로 바꾸면 늦게 돌아서 화면이 번쩍여요)
import fs from 'node:fs'
import path from 'node:path'

export default function communityFallback() {
  let config

  const rewrite = (req, _res, next) => {
    if (req.method !== 'GET' && req.method !== 'HEAD') return next()
    const url = new URL(req.url, 'http://x')
    const p = url.pathname
    // 닉네임에는 점이 들어갈 수 있어요. 나머지는 확장자가 있으면 파일 요청이에요
    if ((p === '/community' || p.startsWith('/community/')) && (p.startsWith('/community/user/') || !path.posix.extname(p))) {
      req.url = `/community/index.html${url.search}`
    }
    next()
  }

  return {
    name: 'orbit-community-fallback',
    configResolved(resolved) {
      config = resolved
    },
    configureServer(server) {
      server.middlewares.use(rewrite)
    },
    configurePreviewServer(server) {
      server.middlewares.use(rewrite)
    },
    generateBundle() {
      if (config.build.ssr) return
      this.emitFile({
        type: 'asset',
        fileName: 'community/theme.js',
        source: fs.readFileSync(path.resolve(config.root, 'community/theme.js'), 'utf8'),
      })
    },
  }
}
