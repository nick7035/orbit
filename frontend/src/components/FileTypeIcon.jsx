/**
 * 파일 종류 아이콘: 귀퉁이가 접힌 종이 + 왼쪽으로 삐져나온 확장자 띠.
 * ReUI File Type(reui.io/components/file-type)의 모양을 SVG 로 다시 그렸어요.
 * 색은 확장자 묶음마다 하나 (PDF 주황, 문서 파랑, 표 초록, 발표 빨강, 사진 보라 …), 모르는 확장자는 회색.
 *   <FileTypeIcon name="요구사항.md" size={48} />   size = 높이(px)
 */
const GROUPS = [
  { color: '#ea580c', exts: ['pdf'] },
  { color: '#2563eb', exts: ['doc', 'docx', 'rtf', 'odt', 'pages'] },
  { color: '#0284c7', exts: ['hwp', 'hwpx'] },
  { color: '#16a34a', exts: ['xls', 'xlsx', 'csv', 'tsv', 'ods', 'numbers'] },
  { color: '#dc2626', exts: ['ppt', 'pptx', 'key', 'odp'] },
  { color: '#7c3aed', exts: ['jpg', 'jpeg', 'gif', 'webp', 'heic', 'bmp', 'svg', 'avif'] },
  { color: '#ca8a04', exts: ['png'] },
  { color: '#db2777', exts: ['mp4', 'mov', 'avi', 'mkv', 'webm'] },
  { color: '#0891b2', exts: ['mp3', 'wav', 'm4a', 'aac', 'flac', 'ogg'] },
  { color: '#9333ea', exts: ['fig', 'sketch', 'psd', 'ai', 'xd'] },
  { color: '#0d9488', exts: ['html', 'css', 'js', 'jsx', 'ts', 'tsx', 'java', 'py', 'json', 'xml', 'sql', 'c', 'cpp', 'go', 'kt', 'sh', 'yml', 'yaml'] },
  { color: '#52525b', exts: ['zip', 'rar', '7z', 'tar', 'gz', 'txt', 'md', 'log', 'ttf', 'otf', 'woff', 'woff2'] },
]
const COLOR = new Map(GROUPS.flatMap((g) => g.exts.map((e) => [e, g.color])))
const FALLBACK = '#71717a'

/** 파일 이름에서 확장자 (점 없으면 '') */
export function extOf(name = '') {
  const i = name.lastIndexOf('.')
  return i > 0 && i < name.length - 1 ? name.slice(i + 1).toLowerCase() : ''
}

export default function FileTypeIcon({ name, size = 40, className }) {
  const ext = extOf(name)
  const label = (ext || 'file').slice(0, 4).toUpperCase()
  const color = COLOR.get(ext) ?? FALLBACK
  const fontSize = label.length >= 4 ? 6.4 : 7.6
  return (
    <svg className={`ftype ${className ?? ''}`} width={(size * 40) / 48} height={size} viewBox="0 0 40 48" role="img"
      aria-label={ext ? `${ext.toUpperCase()} 파일` : '파일'}>
      <path className="ftype-page" d="M9 1.5h16.4L35.5 11.6V43A3.5 3.5 0 0 1 32 46.5H9A3.5 3.5 0 0 1 5.5 43V5A3.5 3.5 0 0 1 9 1.5z" />
      <path className="ftype-fold" d="M25.4 1.5V8.1a3.5 3.5 0 0 0 3.5 3.5h6.6" />
      <rect x="1" y="25" width={label.length >= 4 ? 27 : 24} height="12" rx="3" fill={color} />
      <text x={(label.length >= 4 ? 27 : 24) / 2 + 1} y="31.4" textAnchor="middle" dominantBaseline="middle" fill="#fff"
        fontSize={fontSize} fontWeight="700" letterSpacing="0.02em" fontFamily="var(--font-sans)">{label}</text>
    </svg>
  )
}

/** 폴더 아이콘 (같은 크기 규칙) */
export function FolderTypeIcon({ size = 40, className }) {
  return (
    <svg className={`ftype ftype-folder ${className ?? ''}`} width={(size * 44) / 48} height={size} viewBox="0 0 44 48" aria-hidden="true">
      <path className="ftype-folder-back" d="M3 12.5A3.5 3.5 0 0 1 6.5 9h9.3a3.5 3.5 0 0 1 2.6 1.2l2.2 2.4a3.5 3.5 0 0 0 2.6 1.2h14.3a3.5 3.5 0 0 1 3.5 3.5V38a3.5 3.5 0 0 1-3.5 3.5h-31A3.5 3.5 0 0 1 3 38z" />
      <path className="ftype-folder-front" d="M3 19.5A3.5 3.5 0 0 1 6.5 16h31a3.5 3.5 0 0 1 3.5 3.5V38a3.5 3.5 0 0 1-3.5 3.5h-31A3.5 3.5 0 0 1 3 38z" />
    </svg>
  )
}
