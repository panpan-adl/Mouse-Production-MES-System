<script setup lang="ts">
import { onBeforeUnmount, onMounted } from 'vue'
defineProps<{ title: string; entering?: boolean; identityName?: string; identityCode?: string }>()
const focusDots = Array.from({ length: 16 }, (_, i) => {
 const angle = i * Math.PI * 2 / 16
 return { x: 50 + 42 * Math.cos(angle), y: 50 + 42 * Math.sin(angle), r: 1.2 + i * .16, opacity: .2 + i * .05 }
})
const emit = defineEmits<{ done: [] }>()
let timer: ReturnType<typeof setTimeout>
onMounted(() => { timer = setTimeout(() => emit('done'), 2000) })
onBeforeUnmount(() => clearTimeout(timer))
</script>

<template>
  <Teleport to="body">
    <div class="notice-shade">
      <section class="notice" :class="{ 'entering-notice': entering }" role="status" aria-live="polite">
        <div class="success-symbol" aria-hidden="true"><svg class="focus-orbit" viewBox="0 0 100 100"><circle v-for="(dot,i) in focusDots" :key="i" :cx="dot.x" :cy="dot.y" :r="dot.r" :opacity="dot.opacity" /></svg><span class="focus-circle focus-circle-outer"/><span class="focus-circle focus-circle-inner"/><span class="symbol-glow"/><span class="symbol-disc"/><svg viewBox="0 0 64 64"><circle class="symbol-ring" cx="32" cy="32" r="26"/><path class="symbol-check" d="M20 33l8 8 17-19"/></svg></div>
        <template v-if="entering"><h2 class="entering-welcome">欢迎回来，{{ identityName }}</h2><p class="entering-id">ID: {{ identityCode }}</p></template><h2 v-else>{{ title }}</h2>
        <div class="notice-details"><span v-if="entering" class="entering-loading" aria-label="正在进入系统">正在进入系统<span class="loading-ellipsis" aria-hidden="true"><i>.</i><i>.</i><i>.</i></span></span><slot v-else /></div><span class="notice-progress" aria-hidden="true"/>
      </section>
    </div>
  </Teleport>
</template>

<style scoped>
.notice-shade { position:fixed;inset:0;z-index:2000;display:grid;place-items:center;padding:24px;background:rgba(25,35,31,.3);backdrop-filter:blur(4px);animation:shade-in .25s ease-out both; }
.notice { position:relative;isolation:isolate;overflow:hidden;box-sizing:border-box;width:min(100%,430px);padding:42px 32px 36px;text-align:center;color:#254a3c;border:1px solid rgba(255,255,255,.85);border-radius:24px;background:linear-gradient(160deg,#fff 45%,#f5faf7);box-shadow:0 28px 80px #132c252b,0 5px 18px #132c2512,inset 0 1px 0 white;animation:notice-arrive .65s cubic-bezier(.22,1,.36,1) both; }
.success-symbol { position:relative;width:96px;height:96px;margin:0 auto 24px;display:grid;place-items:center; }
.symbol-disc,.symbol-glow { position:absolute;border-radius:50%;pointer-events:none; }
.symbol-disc { inset:9px;background:linear-gradient(145deg,#e9fbf1,#cceedd);box-shadow:inset 0 1px 2px #fff,0 5px 18px #31895c10;animation:success-breathe 2s ease-in-out .55s infinite; }
.symbol-glow { inset:0;background:radial-gradient(circle,#66cc9733,transparent 72%);filter:blur(6px);animation:glow-breathe 2s ease-in-out .55s infinite; }
.success-symbol svg { position:relative;width:72px;height:72px;fill:none;stroke:#23865a;stroke-linecap:round;stroke-linejoin:round; }
.symbol-ring { stroke-width:1;stroke-opacity:.2;stroke-dasharray:164;stroke-dashoffset:164;animation:draw-ring .65s ease-out .12s forwards; }
.symbol-check { stroke-width:3;stroke-dasharray:44;stroke-dashoffset:44;animation:draw-check .5s cubic-bezier(.4,0,.2,1) .35s forwards; }
h2 { margin:0 0 16px;font-size:27px;font-weight:650;letter-spacing:-.5px;line-height:1.35;animation:copy-in .45s ease-out .2s both; }
.notice-details { font-size:14px;line-height:1.9;color:#6b7c72;animation:copy-in .45s ease-out .3s both; }
.notice-details :slotted(p) { margin:0; }
.notice-progress { position:absolute;bottom:0;left:0;height:3px;width:100%;background:linear-gradient(90deg,#a6d7b9,#388d65);transform-origin:left;animation:countdown 2s linear forwards;opacity:.6; }
@keyframes shade-in { from{opacity:0}to{opacity:1} }
@keyframes notice-arrive { 0%{opacity:0;transform:translateY(24px) scale(.96)}65%{opacity:1;transform:translateY(-3px) scale(1.008)}100%{opacity:1;transform:translateY(0) scale(1)} }
@keyframes draw-ring { to{stroke-dashoffset:0} }
@keyframes draw-check { to{stroke-dashoffset:0} }
@keyframes success-breathe { 0%,100%{transform:scale(1)}50%{transform:scale(1.05)} }
@keyframes glow-breathe { 0%,100%{opacity:.5;transform:scale(1)}50%{opacity:.9;transform:scale(1.1)} }
@keyframes copy-in { from{opacity:0;transform:translateY(5px)}to{opacity:1;transform:translateY(0)} }
@keyframes countdown { to{transform:scaleX(0)} }
@media(prefers-reduced-motion:reduce){.notice-shade,.notice,.symbol-disc,.symbol-glow,h2,.notice-details,.notice-progress{animation:none}.symbol-ring,.symbol-check{animation:none;stroke-dashoffset:0}.notice-progress{display:none}}
@media(max-width:480px){.notice{padding:32px 22px 30px;border-radius:20px}h2{font-size:24px}.success-symbol{margin-bottom:18px}}
/* Focus rings resolve into the existing success check. */
.success-symbol { width:112px;height:112px;margin-bottom:22px; }
.symbol-disc { inset:22px;animation:focus-disc .9s ease-out both,success-breathe 2s ease-in-out .9s infinite; }
.symbol-glow { inset:12px; }
.success-symbol .focus-orbit { position:absolute;inset:0;width:100%;height:100%;stroke:none;fill:#32966b;transform-origin:center;animation:orbit-turn 1.4s linear infinite,orbit-resolve 1.8s ease forwards; }
.focus-circle { position:absolute;border:1px solid #50b68b33;border-radius:50%;pointer-events:none; }
.focus-circle-outer { inset:11px;animation:focus-contract 1.4s cubic-bezier(.2,.7,.3,1) both; }
.focus-circle-inner { inset:19px;border-color:#50b68b44;animation:focus-contract 1.4s cubic-bezier(.2,.7,.3,1) .12s both; }
.symbol-check { animation-delay:.8s; }
.symbol-ring { animation-delay:.5s; }
@keyframes orbit-turn { from{transform:rotate(-90deg)}to{transform:rotate(270deg)} }
@keyframes orbit-resolve { 0%{opacity:0}15%,65%{opacity:1}100%{opacity:.15} }
@keyframes focus-contract { 0%{opacity:0;transform:scale(1.22)}35%{opacity:1}100%{opacity:.4;transform:scale(.96)} }
@keyframes focus-disc { from{opacity:.2;transform:scale(.7)}to{opacity:1;transform:scale(1)} }
@media(prefers-reduced-motion:reduce){.success-symbol .focus-orbit,.focus-circle,.symbol-disc{animation:none}.success-symbol .focus-orbit{opacity:.3}.symbol-check,.symbol-ring{animation:none;stroke-dashoffset:0}}
.notice.entering-notice { width:min(360px,calc(100vw - 48px));aspect-ratio:1;padding:38px 24px 30px;display:flex;flex-direction:column;align-items:center;justify-content:center;border-radius:28px;background:#fffefa; }
.entering-notice .success-symbol { width:156px;height:156px;margin:0 auto 24px;flex-shrink:0; }
.entering-notice .symbol-disc,.entering-notice .symbol-glow,.entering-notice .focus-circle,.entering-notice .success-symbol>svg:not(.focus-orbit),.entering-notice .notice-progress { display:none; }
.entering-notice .success-symbol .focus-orbit { animation:orbit-turn 1.4s linear infinite;opacity:1; }
.entering-notice .focus-orbit circle { transform-box:fill-box;transform-origin:center;transform:scale(1.45); }
.entering-notice h2 { font-size:23px;letter-spacing:0;margin:0 0 12px; }
.entering-notice .notice-details { font-size:14px; }
@media(prefers-reduced-motion:reduce){.entering-notice .success-symbol .focus-orbit{animation:none}}
.entering-notice .success-symbol::before { content:'';position:absolute;inset:4px;border-radius:50%;background:conic-gradient(from 0deg,transparent 0deg,transparent 180deg,#58b68b0a 225deg,#58b68b55 310deg,#58b68b18 350deg,transparent 360deg);mask:radial-gradient(circle,transparent 48%,#000 59%,#000 68%,transparent 76%);filter:blur(6px);pointer-events:none;animation:orbit-turn 1.4s linear infinite,orbit-glow 1.8s ease-in-out infinite; }
.entering-notice .success-symbol .focus-orbit { filter:drop-shadow(0 0 3px #58b68b55); }
@keyframes orbit-glow { 0%,100%{opacity:.45}50%{opacity:.9} }
@media(prefers-reduced-motion:reduce){.entering-notice .success-symbol::before{animation:none;opacity:.45}}

.entering-identity { display:grid;gap:5px;line-height:1.25; }
.entering-notice .success-symbol { margin-bottom:18px; }
.entering-notice .entering-welcome { font-size:24px;font-weight:700;line-height:1.4;margin:0 0 7px;color:#254a3c; }
.entering-id { margin:0 0 20px;color:#929b95;font-size:13px;line-height:1.5; }
.entering-loading { color:#929b95;font-size:13px; }
.loading-ellipsis { display:inline-flex;width:13px;text-align:left; }
.loading-ellipsis i { font-style:normal;animation:loading-dot 1.2s ease-in-out infinite; }
.loading-ellipsis i:nth-child(2) { animation-delay:.15s; }.loading-ellipsis i:nth-child(3) { animation-delay:.3s; }
@keyframes loading-dot { 0%,70%,100%{opacity:.2}35%{opacity:1} }
@media(prefers-reduced-motion:reduce){.loading-ellipsis i{animation:none;opacity:1}}
</style>