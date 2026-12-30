// npm run build 마지막 단계: 소개 사이트 주소(/, /about, /download …)를 미리 그린 HTML 로 dist 에 써요.
//   dist/index.html            → / (소개 첫 화면)
//   dist/about/index.html      → /about …
//   dist/app.html              → 앱 껍데기 (그 밖의 모든 주소. nginx 가 try_files 로 여기로 보내요)
// 검색엔진·링크 미리보기는 그려진 글을 바로 읽고, 브라우저에서는 React 가 그 HTML 을 이어받아요.
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const dist = path.join(root, 'dist')
const ssrDir = path.join(root, 'dist-ssr')

const esc = (t) => t.replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;')

const shell = fs.readFileSync(path.join(dist, 'index.html'), 'utf8')
fs.writeFileSync(path.join(dist, 'app.html'), shell)

const { render, PATHS, META } = await import(pathToFileURL(path.join(ssrDir, 'ssr.js')).href)

// 소개 화면 모양(marketing.css)은 나눠 불러오는 MarketingLayout 조각에 들어 있어요.
// 그대로 두면 JS 가 그 조각을 받기 전까지 미리 그린 HTML 이 모양 없이 잠깐 보여요.
// 그래서 미리 그린 페이지의 <head> 에 그 CSS 를 처음부터 걸어 둬요. 나중에 조각이 불러와져도 Vite 가 같은 주소는 다시 안 받아요
const marketingCss = fs.readdirSync(path.join(dist, 'assets')).filter((f) => /^MarketingLayout-[\w-]+\.css$/.test(f))
if (marketingCss.length !== 1) {
  throw new Error(`소개 화면 CSS(MarketingLayout-*.css)를 하나 찾아야 하는데 ${marketingCss.length}개예요`)
}
const cssLink = `<link rel="stylesheet" crossorigin href="/assets/${marketingCss[0]}">\n  </head>`
if (!shell.includes('</head>')) throw new Error('index.html 에서 </head> 를 못 찾았어요')

for (const url of PATHS) {
  const body = await render(url)
  // data-ssr 에 그린 주소를 적어 둬요. main.jsx 는 지금 주소와 같을 때만 이어받고, 다르면 새로 그려요
  if (!shell.includes('<div id="root"></div>') || !/<title>[^<]*<\/title>/.test(shell)) {
    throw new Error('index.html 에서 <div id="root"></div> 나 <title> 을 못 찾았어요')
  }
  const [title, desc] = META[url] ?? META['/']
  const head = `<title>${esc(title)}</title>\n    <meta name="description" content="${esc(desc)}" />`
    + `\n    <meta property="og:title" content="${esc(title)}" />\n    <meta property="og:description" content="${esc(desc)}" />`
    + `\n    <meta property="og:type" content="website" />`
  const html = shell
    .replace(/<title>[^<]*<\/title>/, head)
    .replace(/\s*<\/head>/, `\n    ${cssLink}`)
    .replace('<div id="root"></div>', `<div id="root" data-ssr="${url}">${body}</div>`)
  const file = url === '/' ? path.join(dist, 'index.html') : path.join(dist, url.slice(1), 'index.html')
  fs.mkdirSync(path.dirname(file), { recursive: true })
  fs.writeFileSync(file, html)
  console.log(`prerender ${url.padEnd(12)} → ${path.relative(root, file)} (${(html.length / 1024).toFixed(1)} KB)`)
}
fs.rmSync(ssrDir, { recursive: true, force: true })
