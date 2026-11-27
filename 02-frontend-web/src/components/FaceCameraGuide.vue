<script setup lang="ts">
withDefaults(defineProps<{ active?: boolean; caption?: string }>(), {
  active: false,
  caption: '请正对镜头，将面部放在圆圈内并保持稳定',
})
</script>
<template>
  <figure class="guide">
    <div class="frame">
      <slot />
      <div class="halo" aria-hidden="true" />
      <div v-if="active" class="scan" aria-hidden="true"><i /></div>
    </div>
    <figcaption>{{ caption }}</figcaption>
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
figcaption { margin: 10px 0; text-align: center; font-size: 14px; font-weight: 600; }
</style>
