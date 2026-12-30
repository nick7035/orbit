import { useParams } from 'react-router-dom'
import { useLoginUser } from '../../../../src/auth.js'
import { getRecipe } from '../../client.js'
import LoadState from '../../components/LoadState.jsx'
import { PageSkeleton } from '../../components/Skeleton.jsx'
import { useLoad } from '../../lib/useLoad.js'
import NotFoundPage from '../NotFoundPage.jsx'
import RecipeForm from './RecipeForm.jsx'

export default function EditPage() {
  const { id } = useParams()
  const userId = useLoginUser()?.id
  // key: 다른 글의 고치기로 바로 옮겨 가거나 다른 계정으로 바뀌면 처음부터 다시 그려요
  return id === undefined ? <RecipeForm userId={userId} key={`new/${userId}`} /> : <Edit id={id} userId={userId} key={`${id}/${userId}`} />
}

function Edit({ id, userId }) {
  const { data, error, retry } = useLoad(() => getRecipe(id), id)

  // 남의 글은 고칠 수 없어서 없는 것처럼 보여요
  if (error?.status === 404 || error?.status === 400 || (data && !data.mine)) return <NotFoundPage what="설계도예요" />
  if (!data) return <LoadState error={error} retry={retry}><PageSkeleton /></LoadState>
  return <RecipeForm recipe={data} userId={userId} />
}
