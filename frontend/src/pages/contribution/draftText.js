/** AI 가 묶어 준 글을 고칠 수 있는 글 하나로: 소제목 줄 + 글, 묶음 사이는 한 줄 띄워요 */
export const draftText = (sections) => (sections ?? []).map((s) => `■ ${s.title}\n${s.body}`).join('\n\n')
