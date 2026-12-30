// 작업 순서 글("화면 → 서버 → 배포")을 단계로 나눠요.
// 서버의 발사 카드 나누기(FollowCards.java 의 steps)와 같은 규칙이에요. 한쪽을 바꾸면 같이 바꿔요

const LINES = /\r\n|\r|\n/
// ">" 는 앞뒤가 띄어져 있을 때만. 뒤가 숫자면 "60 > 30" 같은 비교라 나누지 않아요
const ARROWS = /→|->|=>|⇒|\s+>\s+(?![\s\d])/
// 앞의 번호 · 글머리표. "1." 은 뒤에 공백이 있을 때만 (1.0 배포 는 그대로)
const BULLET = /^(?:\d{1,3}\.(?=\s)|\d{1,3}\)|\(\d{1,3}\)|[\u2460-\u2473]|[-*•·](?=\s|$))\s*/

export function splitSteps(text) {
  return (text ?? '')
    .split(LINES)
    .flatMap((line) => line.trim().split(ARROWS))
    .map((step) => step.trim().replace(BULLET, '').trim())
    .filter(Boolean)
}
