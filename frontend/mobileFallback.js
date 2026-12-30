import { isMobilePath } from './src/paths.js'

export default function mobileFallback() {
  function install(server) {
    server.middlewares.use((req, res, next) => {
      if (req.method !== 'GET' && req.method !== 'HEAD') return next()
      const url = new URL(req.url, 'http://localhost')
      if (url.pathname === '/mobile/index.html') {
        res.writeHead(302, { Location: '/m' + url.search })
        return res.end()
      }
      if (isMobilePath(url.pathname)) req.url = '/mobile/index.html' + url.search
      next()
    })
  }
  return { name: 'orbit-mobile', configureServer: install, configurePreviewServer: install }
}
