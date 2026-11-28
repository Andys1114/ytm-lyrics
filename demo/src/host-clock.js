export function mediaPositionAt(sample, now) {
  const time = sample.positionMs + (sample.playing ? Math.max(0, now - sample.receivedAt) * sample.speed : 0);
  return Math.max(0, sample.durationMs > 0 ? Math.min(sample.durationMs, time) : time);
}
export function positionAt(sample, now) {
  return mediaPositionAt(sample,now) + (sample.offsetMs ?? 0);
}
export function timelineSample(data, initial, now) {
  const clock = initial?.serial === data.serial ? initial : {positionMs:0,playing:false,speed:1,epoch:0};
  return {...clock,serial:data.serial,durationMs:data.durationMs,receivedAt:now};
}
export function isSeek(previous, next, now) {
  return previous.serial !== next.serial || previous.epoch !== next.epoch
    || previous.playing !== next.playing || previous.speed !== next.speed
    || (previous.offsetMs ?? 0) !== (next.offsetMs ?? 0)
    || Math.abs(positionAt(previous, now) - positionAt(next, now)) > 350;
}
