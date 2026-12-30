import { useEffect, useState } from 'react'
import Icon from '../../components/Icon.jsx'
import MarketingLayout from './MarketingLayout.jsx'
import { Frame, useStep } from './Previews.jsx'

const TITLE = '동아리 출석 체크 앱'
const TASKS = ['출석 화면 만들기', 'QR 로 체크하기', '기록 저장하기', '배포하기']

function BlueprintHeader() {
  return (
    <div className="omp-lp-header">
      <strong>{TITLE}</strong>
      <div className="omp-tags">
        <span className="omp-muted">별하늘</span>
        <span className="omp-chip accent">앱 · 도구</span>
        <span className="omp-chip">Claude Code</span>
      </div>
    </div>
  )
}

function LaunchPreview() {
  const [currentStep, ref] = useStep(5, 1700)
  // 움직임 줄이기 설정에서도 첫 렌더링은 미리 만든 HTML과 같은 단계로 맞춰요.
  const [mounted, setMounted] = useState(false)
  useEffect(() => setMounted(true), [])
  const step = mounted ? currentStep : 0
  const done = step === 4
  return (
    <Frame label="설계도를 발사하는 예시 화면">
      <div className="omp-lp-launch" ref={ref}>
        <div className="omp-lp-source">
          <strong className="omp-muted">설계도</strong>
          <BlueprintHeader />
          <ol>
            {TASKS.map((task) => <li key={task}>{task}</li>)}
          </ol>
          <span className={`btn btn-primary omp-lp-button${step === 1 ? ' is-pressed' : ''}`}>내 Orbit 으로 발사</span>
        </div>
        <div className="omp-lp-space">
          <strong>개인 공간</strong>
          <div className="omp-lp-slot">
            <strong><Icon name="checklist" size={16} /> 할 일</strong>
            <div className={`omp-card ${step >= 2 ? 'omp-lp-enter' : 'omp-lp-hidden'}`}>
              <strong>{TITLE}<span className="num">{done ? '1/4' : '0/4'}</span></strong>
              {TASKS.map((task, i) => (
                <div className="omp-lp-task" key={task}>
                  <span>{done && i === 0 && <Icon name="check" size={14} />}</span>
                  {task}
                </div>
              ))}
            </div>
          </div>
          <div className="omp-lp-slot">
            <strong><Icon name="cloud" size={16} /> 클라우드</strong>
            <div className={step >= 3 ? 'omp-lp-enter' : 'omp-lp-hidden'}>
              <strong><Icon name="folder" size={15} /> Launchpad 설계도 / {TITLE}</strong>
              <div className="omp-tags">
                {['시작하기.md', '프롬프트.md', 'CLAUDE.md'].map((file) => (
                  <span className="omp-chip" key={file}><Icon name="file" size={12} />{file}</span>
                ))}
              </div>
            </div>
          </div>
        </div>
        <span className={`omp-toast${done ? ' is-on' : ''}`}>설계도가 「개인 공간」에 들어갔어요</span>
      </div>
    </Frame>
  )
}

function BlueprintPreview() {
  return (
    <Frame label="설계도 예시 화면">
      <div className="omp-lp-doc">
        <BlueprintHeader />
        <strong>프롬프트</strong>
        <p>동아리원이 QR 을 찍으면 출석으로 기록되는 화면을 만들어 줘.</p>
        <span className="omp-muted">→ QR 화면과 출석 목록이 생겼어요</span>
        <p>같은 사람이 두 번 찍으면 한 번만 세 줘.</p>
        <span className="omp-muted">→ 중복 출석이 사라졌어요</span>
        <strong>AI에게 준 설정</strong>
        <div className="omp-tags">
          <span className="omp-chip">규칙 파일 CLAUDE.md</span>
          <span className="omp-chip">스킬 화면 검수</span>
        </div>
        <strong>막혔던 곳</strong>
        <span>휴대폰에서 카메라가 안 열렸어요. https 주소로 바꾸니 됐어요.</span>
      </div>
    </Frame>
  )
}

/** /launchpad — 커뮤니티(Orbit Launchpad) 소개. 커뮤니티 앱(/community)은 따로 만든 화면이라 <Link> 가 아니라 <a> 로 새 창에서 열어요. */
export default function LaunchpadPage() {
  return (
    <MarketingLayout>
      <div className="om-wrap om-lp">
        <section className="om-hero om-short-hero">
          <h1 className="om-h1 om-rise">만든 과정을 올리면,<br />누군가 그대로 발사해요</h1>
          <p className="om-lead om-rise d1">Orbit Launchpad 는 AI로 만든 것과 만든 과정을 설계도로 나누는 커뮤니티예요.</p>
          <div className="om-short-actions om-rise d2">
            <a className="btn btn-primary om-btn-lg" href="/community" target="_blank" rel="noopener">커뮤니티 열기</a>
            <a className="btn btn-surface om-btn-lg" href="/community/new" target="_blank" rel="noopener">설계도 올리기</a>
          </div>
          <p className="om-hero-note">둘러보기는 로그인 없이도 돼요.</p>
          <div className="om-hero-shot om-rise d3">
            <LaunchPreview />
          </div>
        </section>

        <section className="om-feature">
          <div className="om-feature-text">
            <span className="om-eyebrow">설계도</span>
            <h2 className="om-h2">결과물만이 아니라, 어떻게 만들었는지까지</h2>
            <p className="om-lead">완성된 화면만 보고는 따라 만들기 어려워요. 설계도에는 AI에게 뭐라고 시켰는지, 어디서 막혔는지가 순서대로 남아요.</p>
            <ul className="om-checks">
              <li><Icon name="check" size={16} />쓴 순서대로 정리한 프롬프트와 그 결과</li>
              <li><Icon name="check" size={16} />스킬 · MCP · 규칙 파일처럼 AI에게 준 설정</li>
              <li><Icon name="check" size={16} />도구와 모델, 역할을 나눈 방법</li>
              <li><Icon name="check" size={16} />막혔던 곳과 고친 프롬프트</li>
            </ul>
          </div>
          <BlueprintPreview />
        </section>

        <section className="om-sec">
          <div className="om-sec-head">
            <span className="om-eyebrow">발사</span>
            <h2 className="om-h2">마음에 들면 내 Orbit 으로 발사</h2>
            <p className="om-lead">설계도의 작업 순서는 할 일 카드 한 장의 체크리스트로, 프롬프트와 설정은 클라우드 파일로 들어가요.</p>
          </div>
          <ol className="om-steps">
            <li>
              <span className="om-step-no">STEP 1</span>
              <h3>넣을 곳 고르기</h3>
              <p>나만 보는 개인 공간이나, 내가 팀장 · 관리자인 팀을 골라요. 개인 공간이 없으면 처음 발사할 때 새로 생겨요.</p>
            </li>
            <li>
              <span className="om-step-no">STEP 2</span>
              <h3>카드와 파일 확인</h3>
              <p>생길 할 일 카드와 파일을 미리 보고, 필요한 것만 골라 넣어요.</p>
            </li>
            <li>
              <span className="om-step-no">STEP 3</span>
              <h3>AI와 만들기</h3>
              <p>Windows 앱에서는 Claude Code 로 바로 시작하고, 브라우저에서는 ZIP 으로 받아 쓰던 AI 도구에 넣어요.</p>
            </li>
          </ol>
        </section>

        <section className="om-sec">
          <div className="om-sec-head">
            <span className="om-eyebrow">올리기</span>
            <h2 className="om-h2">다 만든 뒤에 정리해도 늦지 않아요</h2>
            <p className="om-lead">빈 칸을 처음부터 채우지 않아도 돼요.</p>
          </div>
          <div className="om-grid cols-2">
            <div className="om-tile">
              <span className="om-ic"><Icon name="folder" size={18} /></span>
              <h3>Orbit 팀에서 가져오기</h3>
              <p>팀과 저장소를 고르면 기술 스택, 설정 파일, 끝낸 카드를 읽어 와요. 고른 것만 빈 칸에 채워요.</p>
            </div>
            <div className="om-tile">
              <span className="om-ic"><Icon name="sparkles" size={18} /></span>
              <h3>AI에게 정리 맡기기</h3>
              <p>양식을 복사해 만든 AI 세션에 붙여 넣고, 받은 답을 다시 붙여 넣으면 빈 칸이 채워져요.</p>
            </div>
          </div>
        </section>

        <section className="om-sec">
          <h2 className="om-h2 om-sec-head is-center">올린 뒤에도 이어져요</h2>
          <div className="om-short-points om-lp-points">
            <div>
              <span className="om-ic"><Icon name="flag" size={18} /></span>
              <h3>콘테스트</h3>
              <p>한 달에 한 번 주제를 정해 설계도를 모으고, 수상작은 유저 투표로 정해요.</p>
            </div>
            <div>
              <span className="om-ic"><Icon name="image" size={18} /></span>
              <h3>이 설계도로 만들었어요</h3>
              <p>발사한 사람이 자기 결과물을 설계도 아래에 올려요.</p>
            </div>
            <div>
              <span className="om-ic"><Icon name="bell" size={18} /></span>
              <h3>질문과 팔로우</h3>
              <p>설계도에 질문을 남기고, 팔로우한 사람이 새 설계도를 올리면 알림을 받아요.</p>
            </div>
          </div>
        </section>

        <section className="om-sec">
          <div className="om-sec-head">
            <span className="om-eyebrow">안심하고 나누기</span>
            <h2 className="om-h2">올리기 전에 한 번 더 확인해요</h2>
          </div>
          <dl className="om-spec">
            <div className="om-spec-row"><dt>이름</dt><dd>실명과 이메일 대신 커뮤니티 닉네임만 보여요.</dd></div>
            <div className="om-spec-row"><dt>비밀 키</dt><dd>올릴 때 비밀 키로 보이는 값을 검사하고, 찾으면 올리기를 막아요.</dd></div>
            <div className="om-spec-row"><dt>설정 파일</dt><dd>MCP · 스킬처럼 AI가 그대로 따르는 설정은 운영자가 확인한 뒤에 공개돼요.</dd></div>
            <div className="om-spec-row"><dt>신고</dt><dd>문제가 있는 글은 신고할 수 있고, 운영자가 확인해 숨겨요.</dd></div>
          </dl>
        </section>
      </div>
      <section className="om-cta">
        <h2>다른 사람은 어떻게 만들었을까요?</h2>
        <p>설계도를 둘러보고, 마음에 드는 것부터 발사해 보세요.</p>
        <div className="om-cta-actions">
          <a className="btn btn-primary om-btn-lg" href="/community" target="_blank" rel="noopener">설계도 둘러보기</a>
          <a className="btn btn-surface om-btn-lg" href="/community/contests" target="_blank" rel="noopener">콘테스트 보기</a>
        </div>
      </section>
    </MarketingLayout>
  )
}
