import { get, patch } from '../../../src/api.js'
import { pushTarget } from './rules.js'

// 알림을 눌렀을 때: 아직 있는 곳인지 보고 읽음으로 바꾼 뒤 갈 곳(target)을 알려 줘요. 푸시와 알림 목록이 같이 써요.
export default async function openAlert(id) {
  const path = '/api/notifications/' + id
  const result = await get(path + '/target')
  try {
    await patch(path + '/read')
  } catch (e) {
    if (e.status === 401) throw e
    // 읽음 표시가 늦어져도 알림이 가리키는 곳은 열어요.
  }
  return { ...result, target: pushTarget(result) }
}
