<script setup lang="ts">
import { ref, watch } from 'vue'
const props = defineProps<{ src?: string | null }>()
const failed = ref(false)
watch(() => props.src, () => { failed.value = false })
const dots = (radius: number, count: number, offset: number) => Array.from({ length: count }, (_, i) => {
 const angle = (i * 360 / count + offset) * Math.PI / 180
 return { x: 50 + radius * Math.cos(angle), y: 50 + radius * Math.sin(angle) }
})
const outer = dots(45.5, 14, -105)
const inner = dots(38.5, 14, -90)
</script>
<template>
 <span class="user-avatar" :class="{ 'default-avatar': !src || failed }">
  <img v-if="src && !failed" :src="src" alt="用户头像" @error="failed = true" />
  <svg v-else class="avatar-art" viewBox="0 0 100 100" role="img" aria-label="双圈气泡鼠标头像">
   <circle v-for="(dot,i) in outer" :key="'outer'+i" :cx="dot.x" :cy="dot.y" r="3.5" class="outer-bubble" />
   <circle v-for="(dot,i) in inner" :key="'inner'+i" :cx="dot.x" :cy="dot.y" r="2" class="inner-bubble" />
   <g stroke-linecap="round" stroke-linejoin="round" transform="translate(0 1)">
    <path d="M29 55C28 51 31 47 36 42C44 34 55 29 62 32C69 34 75 41 74 48C74 54 67 56 62 59C55 63 51 68 44 68C37 68 30 63 29 55Z" class="mouse-side" />
    <path d="M29 54C28 50 33 45 38 41C46 34 56 29 62 32C67 33 70 36 71 39C67 42 63 37 59 40C54 44 55 52 50 58C45 65 34 63 29 57Z" class="mouse-top" />
    <path d="M36 61C36 56 40 53 44 49C48 44 52 36 57 34M30 58C36 64 43 66 49 64" class="mouse-seam" />
    <ellipse cx="45" cy="46" rx="5.1" ry="10" transform="rotate(42 45 46)" class="mouse-wheel-surround" />
    <ellipse cx="45" cy="46" rx="2.3" ry="5.8" transform="rotate(42 45 46)" class="mouse-wheel" />
    <path d="M33 50C39 43 47 37 53 35" class="mouse-highlight" />
   </g>
  </svg>
 </span>
</template>
<style scoped>
.user-avatar{display:inline-flex;align-items:center;justify-content:center;aspect-ratio:1;border-radius:50%;overflow:hidden;flex-shrink:0;vertical-align:middle;isolation:isolate}
.user-avatar.default-avatar{background:#fffdf9;color:#a47f5c}
.user-avatar img{width:100%;height:100%;object-fit:cover}
.user-avatar .avatar-art{width:100%;height:100%;display:block}
.outer-bubble{fill:#b9926c}.inner-bubble{fill:#cfb292}
.mouse-side{fill:#786452;stroke:#66513f;stroke-width:1.1}
.mouse-top{fill:#ead8c4;stroke:#806348;stroke-width:1.1}
.mouse-seam{fill:none;stroke:#b28d67;stroke-width:1}
.mouse-wheel-surround{fill:#c6ae94;stroke:#806348;stroke-width:.9}.mouse-wheel{fill:#786452;stroke:#66513f;stroke-width:.8}
.mouse-highlight{fill:none;stroke:#fffaf2;stroke-width:1;opacity:.85}
@media(forced-colors:active){.outer-bubble,.inner-bubble,.mouse-wheel{fill:CanvasText}.mouse-top{fill:Canvas;stroke:CanvasText}.mouse-seam{stroke:CanvasText}}
</style>