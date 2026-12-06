<template>
  <div
    class="sheet"
    :class="{ picking: selecting }"
    @pointerdown="start"
    @pointermove="track"
    @pointerup="finish"
    @pointercancel="cancel"
    @lostpointercapture="cancel"
  >
    <img :src="src" :alt="label" draggable="false" />
    <StudyPageTextLayer
      v-if="!selecting && textBoxes.length" :boxes="textBoxes" :text="pageText" :range="textRange"
      :disabled="textSelectionDisabled" @selection="emit('text-selection', $event)"
    />
    <div v-if="visibleRegion" class="region" :style="regionStyle" aria-hidden="true"></div>
    <slot />
  </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import StudyPageTextLayer from './StudyPageTextLayer.vue'

const props = defineProps({
  src: { type: String, required: true },
  label: { type: String, required: true },
  selecting: Boolean,
  region: { type: Object, default: null },
  textBoxes: { type: Array, default: () => [] },
  pageText: { type: String, default: '' },
  textRange: { type: Object, default: null },
  textSelectionDisabled: Boolean
})
const emit = defineEmits(['region', 'text-selection'])
const drag = ref(null)
const visibleRegion = computed(() => drag.value ? rectangle(drag.value.start, drag.value.end) : props.region)
const regionStyle = computed(() => Object.fromEntries(
  Object.entries(visibleRegion.value).map(([key, value]) => [
    key === 'x' ? 'left' : key === 'y' ? 'top' : key, value / 10 + '%'
  ])
))

watch(() => props.selecting, selecting => {
  if (!selecting) drag.value = null
})

function point(event) {
  const box = event.currentTarget.getBoundingClientRect()
  const unit = value => Math.round(Math.max(0, Math.min(1, value)) * 1000)
  return { x: unit((event.clientX - box.left) / box.width), y: unit((event.clientY - box.top) / box.height) }
}

function rectangle(start, end) {
  return {
    x: Math.min(start.x, end.x),
    y: Math.min(start.y, end.y),
    width: Math.abs(start.x - end.x),
    height: Math.abs(start.y - end.y)
  }
}

function start(event) {
  if (event.button !== 0 || drag.value) return
  if (!props.selecting) {
    if (!props.textSelectionDisabled) emit('text-selection', null)
    return
  }
  event.preventDefault()
  const start = point(event)
  event.currentTarget.setPointerCapture(event.pointerId)
  drag.value = { pointerId: event.pointerId, start, end: start }
}

function track(event) {
  if (drag.value?.pointerId === event.pointerId) drag.value.end = point(event)
}

function finish(event) {
  if (drag.value?.pointerId !== event.pointerId) return
  const region = rectangle(drag.value.start, point(event))
  drag.value = null
  if (region.width >= 10 && region.height >= 10) emit('region', region)
}

function cancel(event) {
  if (drag.value?.pointerId === event.pointerId) drag.value = null
}
</script>

<style scoped>
.sheet {
  width: fit-content;
  max-width: 100%;
  position: relative;
  margin: 0 auto;
  background: #fff;
  box-shadow: 0 1px 3px #342d261f, 0 14px 36px #342d2616;
}
.sheet img {
  max-width: 100%;
  width: auto;
  max-height: max(360px, calc(100vh - 240px));
  height: auto;
  display: block;
  user-select: none;
}
.sheet.picking {
  cursor: crosshair;
  touch-action: none;
}
.region {
  position: absolute;
  pointer-events: none;
  border: 2px solid #98600d;
  background: #ffe1883b;
  outline: 1px solid #fff9;
}
</style>
