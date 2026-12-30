import { NoPassword, PasswordForm } from '../../../src/pages/user/PasswordCard.jsx'
import { Failure, Header } from '../shell/navigation.jsx'
import useData from '../shell/useData.js'

export default function Password() {
  const me = useData('/api/users/me')
  return <>
    <Header title="비밀번호 바꾸기" back="/m/me" />
    <main className="m-scroll m-password">
      <Failure error={me.error} retry={me.reload} />
      {!me.data ? !me.error && <p>불러오고 있어요…</p>
        : me.data.hasPassword === false
          // 비밀번호 찾기는 휴대폰 화면에 없어서 문서를 옮겨요. 끝나면 /m/me 로 돌아와요.
          ? <NoPassword email={me.data.email}
              link={<a className="button" href="/password-reset?redirect=%2Fm%2Fme">비밀번호 찾기</a>} />
          : <PasswordForm />}
    </main>
  </>
}
