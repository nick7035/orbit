export function docMenuItems({ opened, ready, fixedName, starred, starDisabled }, actions) {
  const waiting = opened && !ready
  const locked = {
    disabled: waiting || fixedName,
    tip: fixedName ? 'AI 도구가 이 폴더에서 이 이름으로 찾아요' : undefined,
  }
  return [
    ...opened ? [] : [{ key: 'open', label: '열기', icon: 'note' }],
    { key: 'rename', label: '이름 바꾸기…', icon: 'edit', ...locked },
    { key: 'star', label: starred ? '즐겨찾기에서 빼기' : '즐겨찾기', icon: 'star', disabled: starDisabled },
    { key: 'move', label: '다른 폴더로 옮기기…', icon: 'folder', ...locked },
    { key: 'download', label: '내려받기', icon: 'download', disabled: waiting },
    { key: 'cloud', label: '클라우드에서 보기', icon: 'cloud' },
    { key: 'trash', label: '삭제 (휴지통으로)', icon: 'trash', danger: true, disabled: waiting },
  ].map((item) => ({ ...item, onSelect: actions[item.key] }))
}
