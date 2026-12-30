import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import Icon from '../../components/Icon.jsx'
import MarketingLayout, { CtaBand } from './MarketingLayout.jsx'
import { DesktopPreview } from './Previews.jsx'
import { fetchDesktopRelease } from './desktopRelease.js'

/**
 * /download — Windows 데스크톱 앱(desktop/, Electron) 받기.
 * 설치 파일은 `8_데스크톱 설치 파일 만들기.bat` 이 desktop/dist 에 만들고,
 * 화면 서버가 /downloads/latest.json 과 /downloads/Orbit-버전-setup.exe 로 내려 줘요 (frontend/desktopDownloads.js).
 */

function detectOs() {
  const nav = typeof navigator !== 'undefined' ? navigator : {}
  const p = (nav.userAgentData?.platform || nav.platform || nav.userAgent || '').toLowerCase()
  if (p.includes('win')) return 'windows'
  if (p.includes('mac')) return 'mac'
  if (/iphone|ipad|android/.test((nav.userAgent || '').toLowerCase())) return 'mobile'
  if (p.includes('linux')) return 'linux'
  return 'other'
}

function formatSize(bytes) {
  if (!bytes) return ''
  return `${(bytes / 1024 / 1024).toFixed(0)}MB`
}

function formatDate(iso) {
  if (!iso) return ''
  const d = new Date(iso)
  return `${d.getFullYear()}. ${d.getMonth() + 1}. ${d.getDate()}.`
}

const OS_NAME = { mac: 'Mac', linux: 'Linux', mobile: '휴대폰', other: '이 기기' }

const DESKTOP_ONLY = [
  { icon: 'pin', title: '트레이에 머물러요', desc: '창을 닫아도 작업 표시줄 트레이에 남아 팀 대화·알림 연결이 끊기지 않아요. 트레이 메뉴에서 바로 열거나 종료해요.' },
  { icon: 'clock', title: '윈도우와 함께 켜기', desc: '트레이 메뉴에서 [윈도우 시작할 때 켜기]를 켜면 컴퓨터를 켤 때 조용히 같이 켜져요.' },
  { icon: 'code', title: '터미널과 Claude', desc: '실시간 코딩에서 내 PC 폴더를 골라 PowerShell 터미널을 열고, Claude 탭으로 코드를 같이 다뤄요.' },
  { icon: 'screen', title: '공유할 화면 고르기', desc: '회의실에서 화면을 공유할 때 전체 화면이나 원하는 창을 골라 보여 줘요.' },
  { icon: 'download', title: '내려받기 진행 표시', desc: '팀 클라우드에서 받는 파일의 진행 상황을 보고, 끝나면 바로 열거나 폴더에서 찾아요.' },
  { icon: 'moon', title: '앱과 같은 테마', desc: '창 위쪽 막대가 Orbit 화면과 하나로 이어지고, 라이트·다크 테마도 같이 바뀌어요.' },
]

export default function DownloadPage() {
  const [os] = useState(detectOs)
  const [latest, setLatest] = useState(null) // null = 불러오는 중
  const inDesktop = typeof window !== 'undefined' && !!window.orbitDesktop?.isDesktop

  useEffect(() => {
    let alive = true
    fetchDesktopRelease().then((data) => alive && setLatest(data))
    return () => {
      alive = false
    }
  }, [])

  const setup = latest?.files.find((f) => f.kind === 'setup')
  const portable = latest?.files.find((f) => f.kind === 'portable')
  const ready = !!(setup || portable)
  const main = setup || portable

  return (
    <MarketingLayout>
      <div className="om-wrap">
        <section className="om-dl-hero">
          <div>
            <span className="om-eyebrow om-rise">Orbit for Windows</span>
            <h1 className="om-h1 om-rise d1">팀 공간을<br />데스크톱에 두세요</h1>
            <p className="om-lead om-rise d2">
              브라우저 탭 사이에서 찾지 않아도 돼요. 트레이에 머무르며 팀 대화와 알림을 놓치지 않고, 터미널과 화면 공유까지 써요.
            </p>

            <div className="om-dl-box om-rise d3">
              {latest === null ? (
                <button type="button" className="btn btn-primary om-dl-main" disabled>
                  설치 파일 확인 중…
                </button>
              ) : ready ? (
                <>
                  <a className="btn btn-primary om-dl-main" href={main.url} download>
                    <Icon name="download" size={18} />
                    Windows용 다운로드
                  </a>
                  <span className="om-dl-meta">
                    버전 <span className="mono">{latest.version}</span>
                    {' · '}
                    {main.kind === 'setup' ? '설치 파일' : '포터블'} <span className="mono">{formatSize(main.size)}</span>
                    {main.builtAt ? <> · {formatDate(main.builtAt)} 빌드</> : null}
                    {' · '}Windows 10 이상 (64비트)
                  </span>
                  {setup && portable && (
                    <span className="om-dl-alt">
                      <a href={portable.url} download>
                        설치 없이 바로 실행(포터블) 받기 <span className="mono">{formatSize(portable.size)}</span>
                      </a>
                    </span>
                  )}
                </>
              ) : (
                <div className="om-dl-empty" role="status">
                  <strong>이 서버에는 아직 설치 파일이 없어요</strong>
                  <p>
                    서버를 운영하는 PC 에서 <span className="mono">8_데스크톱 설치 파일 만들기.bat</span> 을 실행하면
                    {' '}<span className="mono">desktop\dist</span> 에 설치 파일이 만들어지고, 이 페이지에서 바로 받을 수 있어요.
                  </p>
                </div>
              )}

              {inDesktop && (
                <p className="om-dl-meta" style={{ margin: 0 }}>
                  지금 데스크톱 앱에서 보고 있어요. 받으면 다운로드 폴더에 저장되고 오른쪽 아래에 진행 상황이 보여요.
                  새 버전을 설치하려면 트레이의 [종료]로 앱을 끈 뒤 설치 파일을 실행해 주세요.
                </p>
              )}
              {os !== 'windows' && (
                <p className="om-dl-meta" style={{ margin: 0 }}>
                  지금 보고 있는 {OS_NAME[os]} 용 데스크톱 앱은 아직 없어요. 브라우저에서 <Link to="/login">바로 로그인</Link>해서 같은 기능을 쓸 수 있어요.
                </p>
              )}
            </div>
          </div>
          <div className="om-rise d2">
            <DesktopPreview />
          </div>
        </section>

        {/* 설치 순서 */}
        <section className="om-sec">
          <div className="om-sec-head">
            <span className="om-eyebrow">Get started</span>
            <h2 className="om-h2">세 단계면 끝나요</h2>
          </div>
          <ol className="om-steps">
            <li>
              <span className="om-step-no">STEP 1</span>
              <h3>받아서 설치</h3>
              <p>
                설치 파일을 실행하고 설치할 폴더를 고르면 시작 메뉴와 바탕화면에 Orbit 바로가기가 생겨요.
                설치가 싫다면 포터블 파일을 그냥 실행해도 돼요.
              </p>
            </li>
            <li>
              <span className="om-step-no">STEP 2</span>
              <h3>바로 연결</h3>
              <p>
                켜면 Orbit 서버(orbitstation.co.kr)에 바로 연결돼요. 서버 주소를 따로 적을 필요 없어요.
              </p>
            </li>
            <li>
              <span className="om-step-no">STEP 3</span>
              <h3>로그인하고 팀으로</h3>
              <p>
                브라우저와 같은 계정으로 로그인하면 팀 공간이 그대로 열려요. 새 버전은 앱이 알아서 받아요.
              </p>
            </li>
          </ol>
        </section>

        {/* 데스크톱에서만 */}
        <section className="om-sec">
          <div className="om-sec-head">
            <span className="om-eyebrow">Desktop only</span>
            <h2 className="om-h2">데스크톱 앱에서 더 할 수 있는 것</h2>
            <p className="om-lead">Orbit 의 모든 화면이 앱 안에 있어요. 여기에 PC 에서만 할 수 있는 기능이 더해져요.</p>
          </div>
          <div className="om-grid">
            {DESKTOP_ONLY.map((d) => (
              <div key={d.title} className="om-tile">
                <span className="om-ic"><Icon name={d.icon} size={18} /></span>
                <h3>{d.title}</h3>
                <p>{d.desc}</p>
              </div>
            ))}
          </div>
        </section>

        {/* 사양 */}
        <section className="om-sec">
          <div className="om-sec-head">
            <span className="om-eyebrow">Details</span>
            <h2 className="om-h2">설치 정보</h2>
          </div>
          <dl className="om-spec">
            <div className="om-spec-row"><dt>운영체제</dt><dd>Windows 10 · 11 (64비트)</dd></div>
            <div className="om-spec-row"><dt>파일</dt><dd>설치 파일(<span className="mono">Orbit-버전-setup.exe</span>) · 포터블(<span className="mono">Orbit-버전-portable.exe</span>)</dd></div>
            <div className="om-spec-row"><dt>버전</dt><dd>{ready ? <span className="mono">{latest.version}</span> : '이 서버에 아직 설치 파일이 없어요'}</dd></div>
            <div className="om-spec-row"><dt>업데이트</dt><dd>설치 파일로 설치하면 새 버전을 스스로 받아요. 포터블은 이 페이지에서 새 버전을 다시 받아요.</dd></div>
            <div className="om-spec-row"><dt>설정 저장 위치</dt><dd><span className="mono">%APPDATA%\Orbit\config.json</span> (창 크기·위치)</dd></div>
            <div className="om-spec-row"><dt>필요한 것</dt><dd>Orbit 계정. 앱은 Orbit 서버의 화면을 창으로 띄워요.</dd></div>
            <div className="om-spec-row"><dt>Mac · Linux · 휴대폰</dt><dd>아직 앱이 없어요. 브라우저에서 같은 기능을 쓸 수 있어요.</dd></div>
          </dl>
        </section>
      </div>
      <CtaBand title="계정이 아직 없나요?" text="먼저 브라우저에서 가입하고, 데스크톱 앱에서 같은 계정으로 로그인해요." />
    </MarketingLayout>
  )
}
