// 개발 서버와 vite preview 에서도 배포(nginx)와 같게: 마켓 주소는 market/index.html 로.
// 마켓 주소: /market · /studio · /messages · /contracts (src/paths.js 의 isMarketPath 와 같아요)
import path from 'node:path'

const MARKET = /^\/(market|studio|messages|contracts)(?=\/|$)/

export default function marketFallback() {
  const rewrite = (req, _res, next) => {
    if (req.method !== 'GET' && req.method !== 'HEAD') return next()
    const url = new URL(req.url, 'http://x')
    const p = url.pathname
    // 확장자가 있으면 파일 요청(/market/src/main.jsx 등)이라 건드리지 않아요
    if (MARKET.test(p) && !path.posix.extname(p)) {
      req.url = `/market/index.html${url.search}`
    }
    next()
  }

  return {
    name: 'orbit-market-fallback',
    configureServer(server) {
      server.middlewares.use(rewrite)
    },
    configurePreviewServer(server) {
      server.middlewares.use(rewrite)
    },
  }
}
