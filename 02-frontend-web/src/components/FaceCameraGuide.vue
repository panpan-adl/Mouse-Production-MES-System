<script setup lang="ts">
withDefaults(defineProps<{ active?: boolean; caption?: string; result?: string; snapshot?: string }>(), {
  active: false,
  caption: '请正对镜头，将面部放在圆圈内并保持稳定',
})
</script>
<template>
  <figure class="guide">
    <div class="frame">
      <slot />
      <img v-if="snapshot" :src="snapshot" class="result-frame" alt="已模糊处理的采集画面" />
      <div v-if="result" class="result-overlay" :class="result" aria-hidden="true"><svg viewBox="0 0 64 64"><path v-if="result==='success'" d="M16 33l11 11 22-25"/><path v-else d="M21 21l22 22M43 21L21 43"/></svg></div>
      <div class="halo" aria-hidden="true" />
      <div v-if="active && !result" class="scan" aria-hidden="true"><i /></div>
    </div>
    <figcaption :class="{ 'result-caption': !!result }">{{ caption }}</figcaption>
  </figure>
</template>

<style scoped>
.guide { margin: 12px 0; }
.frame { position: relative; aspect-ratio: 4 / 3; overflow: hidden; border-radius: 16px; background: white; border: 1px solid #e5e9e7; }
.frame :slotted(video), .scan {
  position: absolute; inset: 0; width: 100%; height: 100%;
  clip-path: ellipse(30% 40% at 50% 50%);
}
.frame :slotted(video) { display: block; object-fit: contain; transform: scaleX(-1); }
.halo { position: absolute; width: 60%; height: 80%; left: 20%; top: 10%; border: 3px solid #ffffffcc; border-radius: 50%; box-shadow: 0 0 24px #ffffff99; pointer-events: none; }
.scan { pointer-events: none; }
.scan i { display: block; position: absolute; width: 100%; height: 2px; top: 10%; background: #72f8ca; box-shadow: 0 0 15px 4px #72f8ca; animation: sweep 2s ease-in-out infinite alternate; }
@keyframes sweep { to { top: 89%; } }
@media (prefers-reduced-motion: reduce) { .scan i { animation: none; top: 50%; } }
figcaption { margin: 10px 0; text-align: center; font-size: 17px; font-weight: 600; }

.result-frame { position:absolute;inset:0;width:100%;height:100%;object-fit:contain;transform:scaleX(-1);clip-path:ellipse(30% 40% at 50% 50%);filter:blur(9px); }
.result-overlay { position:absolute;left:20%;top:10%;width:60%;height:80%;border-radius:50%;border:4px solid #389c72;display:grid;place-items:center;background:#16412b18; }
.result-overlay svg { width:34%;height:34%;fill:none;stroke:#2d9b6c;stroke-width:4;stroke-linecap:round;stroke-linejoin:round;filter:drop-shadow(0 2px 3px #fff9); }
.result-overlay.failure { border-color:#ba6359;background:#61312b12; }.result-overlay.failure svg { stroke:#ba6359; }
.result-overlay svg { width:54%;height:54%;stroke-width:4.5; }
.result-overlay.success { border-width:6px;box-shadow:0 0 0 3px #389c721c,0 0 20px 5px #389c7240,inset 0 0 14px #389c721c; }
figcaption.result-caption { margin:16px 0 8px;font-size:24px;font-weight:650;line-height:1.4;color:#285b44; }
@media(max-width:480px){figcaption.result-caption{font-size:21px}}
/* Preserve geometry across capture, pending and result states. */
.halo,.result-overlay { box-sizing:border-box; }
.frame :slotted(video),.result-frame { object-fit:fill; }
figcaption,figcaption.result-caption { box-sizing:border-box;margin:14px 0 8px;min-height:34px;line-height:34px; }
@media(max-width:480px){figcaption,figcaption.result-caption{min-height:32px;line-height:32px}}
</style>
