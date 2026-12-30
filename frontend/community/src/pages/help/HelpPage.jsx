import { Link } from 'react-router-dom'

function Guide({ id, title, intro, action, children, notes }) {
  return (
    <section id={id} aria-labelledby={`help-${id}`} className="cm-panel cm-help-guide">
      <div>
        <h2 id={`help-${id}`}>{title}</h2>
        <p>{intro}</p>
        {action}
      </div>
      <div>
        <ol className="cm-help-steps">{children}</ol>
        <div className="cm-help-notes">
          <h3>알아 두세요</h3>
          <ul>{notes}</ul>
        </div>
      </div>
    </section>
  )
}

export default function HelpPage() {
  return (
    <>
      <div className="cm-list-head">
        <div className="cm-list-intro">
          <h1>도움말</h1>
          <p>Launchpad 가 처음이라면 여기부터 보세요. 설계도를 받아 만들고, 내가 만든 것을 올리는 방법이에요.</p>
        </div>
      </div>
      <nav className="cm-help-nav" aria-label="도움말 차례">
        <a href="#launch">발사하기</a>
        <a href="#build">따라 만들기</a>
        <a href="#upload">설계도 올리기</a>
      </nav>

      <Guide
        id="launch"
        title="발사하기"
        intro="마음에 드는 설계도를 내 Orbit 으로 가져오는 거예요. 작업 순서는 할 일 카드로, 프롬프트와 설정은 클라우드 파일로 들어가요."
        action={<Link className="btn btn-primary" to="/">설계도 둘러보기</Link>}
        notes={<>
          <li>발사는 하루 5번까지 할 수 있어요.</li>
          <li>같은 설계도를 또 넣으면 먼저 넣은 것은 그대로 두고 하나 더 만들어요.</li>
        </>}
      >
        <li>
          <h3>설계도를 골라요</h3>
          <p>첫 화면에서 도구나 카테고리로 골라 보고, 카드를 눌러 자세히 봐요.</p>
        </li>
        <li>
          <h3><b>내 Orbit 으로 발사</b>를 눌러요</h3>
          <p>로그인이 필요해요. 어떤 카드와 파일이 생기는지 먼저 보여 줘요.</p>
        </li>
        <li>
          <h3>넣을 곳을 골라요</h3>
          <p>나만 보는 개인 공간이나, 내가 팀장 · 관리자인 팀에 넣을 수 있어요. 카드나 파일 중 하나만 넣어도 돼요.</p>
        </li>
        <li>
          <h3><b>발사</b>를 눌러요</h3>
          <p>끝나면 <b>보드 열기</b>와 <b>파일 보기</b>로 들어간 것을 바로 볼 수 있어요.</p>
        </li>
      </Guide>

      <Guide
        id="build"
        title="따라 만들기"
        intro="발사한 파일을 AI 에게 주고 똑같이, 또는 내 마음대로 바꿔서 만들어요. 파일이 필요하니 발사할 때 파일을 같이 넣어 주세요."
        notes={<>
          <li>Windows 앱에서는 클라우드에서 발사한 폴더를 열어 버튼 하나로 시작할 수 있어요. <a href="/download" target="_blank" rel="noopener noreferrer">앱 받기</a></li>
          <li>원작자가 쓴 AI 모델이 자동으로 골라지지는 않아요. 같은 모델로 하고 싶다면 설계도에 적힌 모델을 보고 직접 골라 주세요.</li>
          <li>발사 창의 파일 목록에서 이름 옆에 "주의"가 붙은 것은 규칙 파일이나 서브에이전트예요. AI 가 그대로 따르니 쓰기 전에 먼저 읽어 보세요.</li>
        </>}
      >
        <li>
          <h3><b>ZIP으로 받기</b>를 눌러요</h3>
          <p>발사가 끝난 창에 있어요. 창을 닫았다면 설계도에서 <b>내 Orbit 으로 발사</b>를 다시 누르고 넣었던 곳을 고르면 보여요.</p>
        </li>
        <li>
          <h3>내 프로젝트 폴더에 풀어요</h3>
          <p>새로 만든다면 빈 폴더를 하나 만들고 그 안에 풀어 주세요.</p>
        </li>
        <li>
          <h3><b>보낼 말 복사</b>를 눌러 AI 에게 붙여 넣어요</h3>
          <p>그 폴더에서 Claude Code 나 Codex 같은 AI 도구를 켜고 붙여 넣으면, 바꾸고 싶은 것이 있는지 먼저 물어봐요.</p>
        </li>
        <li>
          <h3>다 만들었다면 자랑해 주세요</h3>
          <p>설계도 아래 "이 설계도로 만들었어요"에서 <b>결과물 올리기</b>를 눌러요. 발사한 사람만 올릴 수 있어요.</p>
        </li>
      </Guide>

      <Guide
        id="upload"
        title="설계도 올리기"
        intro="AI 로 만든 것과 만든 과정을 나눠요. 다른 사람이 내 설계도를 발사해서 따라 만들 수 있어요."
        action={<Link className="btn btn-primary" to="/new">설계도 올리기</Link>}
        notes={<>
          <li>이름은 커뮤니티 닉네임으로만 보여요.</li>
          <li>MCP · 스킬 같은 설정의 내용과 링크는 운영자가 확인한 뒤 다른 사람에게 보여요.</li>
          <li>쓰다가 멈춰야 하면 <b>임시저장</b>을 눌러 주세요. 이 브라우저에 남아요.</li>
        </>}
      >
        <li>
          <h3><b>설계도 올리기</b>를 눌러요</h3>
          <p>첫 화면 위쪽에 있어요. 로그인이 필요해요.</p>
        </li>
        <li>
          <h3>빠르게 채워요</h3>
          <p><b>Orbit 팀에서 가져오기</b>나 <b>AI에게 정리 맡기기</b>를 쓰면 빈 칸을 대신 채워 줘요. 직접 써도 돼요.</p>
        </li>
        <li>
          <h3>필수 칸을 채워요</h3>
          <p>제목, 카테고리, 결과물(링크나 사진), 프롬프트 1개, 도구와 모델이에요. 나머지는 쓰고 싶은 것만 채워요.</p>
        </li>
        <li>
          <h3>올리기 전에 확인해요</h3>
          <p>비밀 키가 있으면 올릴 수 없어요. 올리기를 누르면 AI 가 개인정보나 위험한 내용이 있는지 한 번 더 봐요.</p>
        </li>
      </Guide>
    </>
  )
}
