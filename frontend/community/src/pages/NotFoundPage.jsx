import { Link } from 'react-router-dom'

export default function NotFoundPage({ what = '화면이에요' }) {
  return (
    <div className="cm-state">
      <h1>없는 {what}</h1>
      <p>주소가 바뀌었거나 지워졌어요.</p>
      <Link className="btn btn-primary" to="/">설계도 목록으로</Link>
    </div>
  )
}
