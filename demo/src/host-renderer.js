import {LyricPlayer, LayoutReason, MeshGradientRenderer} from '@applemusic-like-lyrics/core';
import {positionAt, mediaPositionAt, isSeek, timelineSample} from './host-clock.js';
import {AlbumBackground} from './album-background.js';

const host = document.querySelector('#lyrics');
function failure(message) {
  document.querySelector('#render-error').textContent = 'AMLL 渲染失败';
  window.YtmLyricsBridge?.failed(String(message).slice(0,200));
}
window.addEventListener('error', event => failure(event.message));
window.addEventListener('unhandledrejection', event => failure(event.reason?.message ?? '组件异常'));
const player = new LyricPlayer();
host.append(player.getElement());
player.setAlignAnchor('top');
player.setAlignPosition(.26);
player.setWordFadeWidth(1);
const reducedMotion = matchMedia('(prefers-reduced-motion: reduce)');
const ambient=document.querySelector('#ambient');
const background=new AlbumBackground({
  createRenderer() {
    const canvas=document.createElement('canvas');
    ambient.append(canvas);
    try {
      const renderer=new MeshGradientRenderer(canvas);
      canvas.addEventListener('webglcontextlost',()=>background.fail(new Error('背景图形上下文丢失')),{once:true});
      return renderer;
    } catch(error) {canvas.remove();throw error;}
  },
  async loadImage(uri) {
    if(!/^data:image\/jpeg;base64,[A-Za-z0-9+/=]+$/.test(uri))throw new Error('封面不是本地 JPEG');
    const image=new Image();image.src=uri;await image.decode();return image;
  },
  paint(frame) {
    const color=/^#[a-f0-9]{6}$/i.test(frame.color)?frame.color:'#24242b';
    document.documentElement.style.setProperty('--album-edge',color);
    // This blurred image remains underneath the WebGL canvas, so losing the
    // background context never takes away the lyric player or its controls.
    const image=/^data:image\/jpeg;base64,[A-Za-z0-9+/=]+$/.test(frame.image)?frame.image:'';
    ambient.style.setProperty('--album-image',image?`url("${image}")`:'none');
  },
  state(value) {ambient.dataset.state=value;},
  report(error) {window.YtmLyricsBridge?.backgroundFailed?.(String(error.message??error).slice(0,160));}
});
player.setEnableSpring(!reducedMotion.matches);
// The source's millisecond timestamps remain the media authority.
player.setOptimizeOptions({tryAdvanceStartTime:false});
let sample = {serial:0,positionMs:0,receivedAt:performance.now(),playing:false,speed:1,epoch:0,durationMs:0};
let lines = [], showTranslation = true, visible = !document.hidden, requestedVisible = true, frameId = 0, lastFrame = performance.now();
let staged = 0, placing = false, appliedPlaying, adjustedRate = false, hasTimeline = false;
let holdTimer = 0, heldUntil = 0;
function updatePlaying(force = false) {
  const playing = visible && sample.playing;
  if (!force && playing === appliedPlaying) return;
  appliedPlaying = playing;
  if (playing) player.resume(); else player.pause();
  syncBackground();
}
function syncBackground() {background.setPlayback(visible && !document.hidden,sample.playing,reducedMotion.matches);}
function loadLines(ms) {
  const rows = lines.map(line => ({startTime:line.startTime,endTime:line.endTime,
    words:line.words.length ? line.words : [{word:line.text,startTime:line.startTime,endTime:line.endTime}],
    translatedLyric:showTranslation ? line.translatedLyric : '',romanLyric:'',isBG:false,isDuet:false}));
  const ticket = ++staged;
  placing = true; host.classList.add('placing');
  if (player.getEnableSpring()) player.setEnableSpring(false);
  player.setLyricLines(rows, ms);
  updatePlaying(true);
  player.update(0);
  // Wait for resize/line measurements before handing this viewport to Android.
  requestAnimationFrame(() => requestAnimationFrame(() => {
    if (ticket !== staged) return;
    player.setCurrentTime(positionAt(sample,performance.now()));
    player.update(0);
    placing = false;
    if (!reducedMotion.matches) player.setEnableSpring(true);
    host.classList.remove('placing');
    window.YtmLyricsBridge?.composed?.(sample.serial);
  }));
}
function sync(next) {
  if (next.serial !== sample.serial) return;
  const now = performance.now();
  const aligned = {...next,durationMs:sample.durationMs,receivedAt:now};
  const seek = isSeek(sample,aligned,now);
  sample = aligned;
  player.setCurrentTime(positionAt(sample,now),seek);
  updatePlaying();
  schedule();
}
function resumeFollow() {
  heldUntil = 0;
  player.resetScroll();
  player.calcLayout(LayoutReason.ConfigChange);
}
function hold() {
  clearTimeout(holdTimer); heldUntil = performance.now() + 3000;
  holdTimer = setTimeout(resumeFollow,3000);
}
host.addEventListener('wheel',hold,{capture:true,passive:true});
host.addEventListener('touchmove',hold,{capture:true,passive:true});
host.addEventListener('touchend',() => {if (heldUntil) hold();},{passive:true});
host.addEventListener('keydown',event => {
  const amount = {ArrowUp:-55,ArrowDown:55,PageUp:-host.clientHeight*.65,PageDown:host.clientHeight*.65}[event.key];
  if (amount === undefined) return;
  event.preventDefault();
  player.getElement().dispatchEvent(new WheelEvent('wheel',{deltaY:amount,bubbles:true,cancelable:true}));
});
player.addEventListener('line-click',event => {
  const line = lines[event.lineIndex];
  if (line) window.YtmLyricsBridge?.seek(sample.serial,line.startTime);
});
function frame(now) {
  frameId = 0;
  if (!visible) return;
  player.setCurrentTime(positionAt(sample,now));
  player.update(Math.min(50,Math.max(0,now-lastFrame))); lastFrame = now;
  // AMLL's word animations default to 1x. Keep their Web Animations playback
  // rates aligned with YTM; never substitute invented word timestamps.
  const rate = sample.speed > 0 ? sample.speed : 1;
  if (rate !== 1 || adjustedRate) {
    for (const animation of player.getElement().getAnimations({subtree:true})) {
      if (animation.id && animation.playbackRate !== rate) animation.playbackRate = rate;
    }
    adjustedRate = rate !== 1;
  }
  schedule();
}
function schedule() { if (visible && hasTimeline && !frameId) frameId = requestAnimationFrame(frame); }
function applyVisibility() {
  visible=requestedVisible && !document.hidden;
  if (visible) {lastFrame=performance.now();schedule();}
  else {if(frameId)cancelAnimationFrame(frameId);frameId=0;}
  updatePlaying();
  syncBackground();
}
window.YtmLyricsHost = Object.freeze({
  setNavigationEdge(overlapDp) {
    const root=document.documentElement;
    const enabled=Number.isFinite(overlapDp) && overlapDp>=0;
    root.toggleAttribute('data-navigation-edge',enabled);
    if(enabled) root.style.setProperty('--navigation-overlap',`${overlapDp}px`);
    else root.style.removeProperty('--navigation-overlap');
  },
  setArtwork:frame=>background.setArtwork(frame),
  setData(data, initial, translation = data.translation, color) {
    clearTimeout(holdTimer); heldUntil = 0;
    lines = data.lines; showTranslation = translation; hasTimeline = lines.length > 0;
    const now = performance.now();
    sample = timelineSample(data,initial,now);
    if (/^#[a-f0-9]{6}$/i.test(color ?? '')) document.documentElement.style.setProperty('--album-edge',color);
    host.classList.toggle('line-only',!data.wordTimed);
    loadLines(positionAt(sample,now)); schedule();
  },
  sync,
  setTranslation(enabled) {
    if (showTranslation === enabled) return;
    const now = performance.now(); sample = {...sample,positionMs:mediaPositionAt(sample,now),receivedAt:now};
    showTranslation = enabled; loadLines(positionAt(sample,now));
  },
  setVisible(value) {
    requestedVisible = value;applyVisibility();
  }
});
reducedMotion.addEventListener('change',() => {if (!placing) player.setEnableSpring(!reducedMotion.matches);syncBackground();});
document.addEventListener('visibilitychange',applyVisibility);
window.addEventListener('pagehide',()=>background.dispose(),{once:true});
window.YtmLyricsBridge?.ready();
schedule();
