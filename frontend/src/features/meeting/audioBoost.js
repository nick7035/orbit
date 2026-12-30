/**
 * 100% 보다 크게 듣기. <audio> 는 원래 크기(100%)까지만 낼 수 있어서, 그 위는 Web Audio 로 키워요.
 * 큰 목소리를 2배로 키우면 소리가 찢어져서, 끝에서 너무 큰 부분만 눌러 줘요.
 */
const LIMIT_DB = -1
const LIMIT_RATIO = 20
// 브라우저의 컴프레서는 전체 소리를 저절로 조금 더 키워요(규격의 makeup gain). 그만큼 미리 빼야 150% 가 정말 150% 예요
const MAKEUP = 10 ** ((-LIMIT_DB * (1 - 1 / LIMIT_RATIO) * 0.6) / 20)

/** stream 을 gain 배로 키운 새 스트림 → { stream, setGain, stop } */
export function boostAudio(ctx, stream, gain) {
  const source = ctx.createMediaStreamSource(stream)
  const amp = ctx.createGain()
  const limiter = ctx.createDynamicsCompressor()
  limiter.threshold.value = LIMIT_DB
  limiter.knee.value = 0
  limiter.ratio.value = LIMIT_RATIO
  limiter.attack.value = 0.002
  limiter.release.value = 0.1
  const trim = ctx.createGain()
  trim.gain.value = 1 / MAKEUP
  const out = ctx.createMediaStreamDestination()
  amp.gain.value = gain
  source.connect(amp).connect(limiter).connect(trim).connect(out)
  return {
    stream: out.stream,
    setGain: (value) => amp.gain.setTargetAtTime(value, ctx.currentTime, 0.02), // 딱 바꾸면 '틱' 소리가 나요
    stop: () => [source, amp, limiter, trim].forEach((n) => n.disconnect()),
  }
}
