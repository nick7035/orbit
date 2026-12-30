import { fileURLToPath } from 'node:url'
import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import desktopDownloads from './desktopDownloads.js'
import mobileFallback from './mobileFallback.js'
import siteFallback from './siteFallback.js'
import communityFallback from './communityFallback.js'
import marketFallback from './marketFallback.js'

const file = (name) => fileURLToPath(new URL(name, import.meta.url))

// 개발 중에는 화면(5173)에서 /api 로 보낸 요청을 서버(8081)로 넘겨요.
// 그래서 CORS 설정이 필요 없어요. (배포할 때는 nginx 가 같은 일을 해요)
export default defineConfig({
  // desktopDownloads: /downloads/... 로 데스크톱 설치 파일(desktop/dist)을 내려 줘요 (다운로드 페이지용)
  // communityFallback: /community 주소, marketFallback: 마켓 주소 (둘 다 siteFallback 보다 앞에 둬야 해요)
  plugins: [react(), desktopDownloads(), communityFallback(), marketFallback(), mobileFallback(), siteFallback()],
  // 각 화면은 따로 빌드해요
  build: {
    rolldownOptions: {
      input: { mobile: file('./mobile/index.html'), index: file('./index.html'), community: file('./community/index.html'), market: file('./market/index.html') },
    },
  },
  server: {
    port: 5173,
    // true → localhost 뿐 아니라 내 IP(예: http://192.168.0.12:5173)로도 접속 가능
    host: true,
    proxy: {
      // ws: true → 실시간 채팅 웹소켓(/api/ws)도 서버로 넘겨요
      '/api': { target: 'http://localhost:8081', ws: true },
    },
  },
})
