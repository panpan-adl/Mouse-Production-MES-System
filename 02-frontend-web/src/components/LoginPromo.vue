<script setup lang="ts">
import { nextTick, onBeforeUnmount, ref } from 'vue'
import { ChevronUp, Film, Play } from 'lucide-vue-next'

defineProps<{ motionEnabled: boolean }>()

const player = ref<HTMLVideoElement>()
const expanded = ref(false)
const failed = ref(false)

async function toggleVideo() {
  expanded.value = !expanded.value
  failed.value = false
  await nextTick()
  if (expanded.value) {
    player.value?.play().catch(() => { /* 浏览器阻止播放时仍可使用原生播放按钮。 */ })
  } else {
    player.value?.pause()
  }
}

function pauseWhenHidden() {
  if (document.hidden) player.value?.pause()
}

document.addEventListener('visibilitychange', pauseWhenHidden)
onBeforeUnmount(() => {
  document.removeEventListener('visibilitychange', pauseWhenHidden)
  player.value?.pause()
})
</script>

<template>
  <section class="login-promo" :class="{ expanded }" aria-label="Mouse MES 产品宣传片">
    <button v-if="!expanded" type="button" class="promo-trigger" aria-expanded="false" @click="toggleVideo">
      <span class="promo-icon"><Film :size="19" /></span>
      <span class="promo-copy"><strong>观看 Mouse MES 产品短片</strong><small>从订单到交付 · 30 秒了解生产全流程</small></span>
      <span class="promo-play"><Play :size="17" fill="currentColor" /></span>
    </button>

    <template v-else>
      <div class="promo-heading">
        <span><Film :size="15" /> 从一份订单，到每一次交付</span>
        <button type="button" aria-expanded="true" @click="toggleVideo"><ChevronUp :size="15" /> 收起视频</button>
      </div>
      <video ref="player" class="promo-player" controls playsinline preload="metadata"
        poster="/media/mousemes-intro-poster.jpg" aria-label="Mouse MES 宣传片，可开启声音或全屏观看"
        @error="failed = true">
        <source src="/media/mousemes-intro.mp4" type="video/mp4" />
        <track kind="captions" src="/media/mousemes-intro.zh.vtt" srclang="zh" label="中文字幕" />
        您的浏览器暂不支持视频播放。
      </video>
      <div class="promo-caption">
        <span>{{ failed ? '短片暂未加载，可刷新页面重试。' : '点击播放后可开启声音或全屏观看' }}</span>
        <a href="/media/mousemes-intro.mp4" target="_blank" rel="noopener">单独观看 →</a>
      </div>
    </template>
  </section>
</template>

<style scoped>
.login-promo{position:relative;width:100%;max-width:580px;margin-top:24px;border:1px solid #dcd4c5;border-radius:12px;background:#fffdf8;overflow:hidden;box-shadow:0 8px 28px #63513908;transition:box-shadow .2s,border-color .2s}
.login-promo:hover{border-color:#cdbda8;box-shadow:0 10px 30px #63513912}
.promo-trigger{width:100%;display:grid;grid-template-columns:auto 1fr auto;align-items:center;gap:12px;padding:13px 15px;text-align:left;color:#655a49;background:linear-gradient(135deg,#fffdf8,#f8f3e9)}
.promo-icon,.promo-play{display:grid;place-items:center;border-radius:50%}.promo-icon{width:34px;height:34px;background:#f0e3d3;color:#9b663c}.promo-play{width:32px;height:32px;background:#6b5138;color:#fff;transition:transform .2s}.promo-trigger:hover .promo-play{transform:scale(1.06)}
.promo-copy{display:flex;min-width:0;flex-direction:column;gap:3px}.promo-copy strong{font-size:12px;font-weight:650}.promo-copy small{font-size:10px;color:#9b8e7b;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.promo-heading{display:flex;align-items:center;justify-content:space-between;gap:10px;padding:12px 15px;color:#655a49}.promo-heading>span,.promo-heading button{display:flex;align-items:center;gap:7px;font-size:11px}.promo-heading>span{font-weight:600}.promo-heading button{color:#8c6944}.promo-heading button:hover{text-decoration:underline}
.promo-player{display:block;width:100%;aspect-ratio:16/9;object-fit:contain;background:#25211c}.promo-caption{display:flex;justify-content:space-between;gap:10px;padding:10px 15px;font-size:10px;line-height:1.6;color:#9b8e7b}.promo-caption a{color:#8c6944;white-space:nowrap}.promo-caption a:hover{text-decoration:underline}
@media(max-width:760px){.login-promo{margin-top:18px;max-width:none}.promo-trigger{padding:11px 12px}.promo-copy small{font-size:9px}.promo-heading{padding:10px 12px}.promo-caption{padding:9px 12px;font-size:9px}}
</style>
