/**
 * 한글처럼 글자를 조합하는 중의 키인지. 이때의 Enter 는 글자를 끝내는 키라서 보내기로 보면 안 돼요.
 * Safari 는 조합을 끝내는 Enter 를 isComposing 이 꺼진 채로 주고, 대신 keyCode 가 229 예요.
 */
export const isComposingKey = (e) => !!(e.nativeEvent ?? e).isComposing || e.keyCode === 229
