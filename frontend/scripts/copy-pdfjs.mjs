import { cpSync } from 'node:fs'

for (const dir of ['cmaps', 'standard_fonts', 'wasm']) {
  cpSync(new URL(`../node_modules/pdfjs-dist/${dir}/`, import.meta.url),
    new URL(`../public/pdfjs/${dir}/`, import.meta.url), { recursive: true })
}
