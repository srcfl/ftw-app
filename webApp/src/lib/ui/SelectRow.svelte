<!--
  A row that picks one of a few, as the iPhone's menu picker: the words, the
  choice on the right, and the browser's own select over the whole row, so a
  tap anywhere opens the system's list.
-->
<script lang="ts">
  import Row from './Row.svelte'
  import type { GlyphName } from './Glyph.svelte'

  interface Props {
    label: string
    icon?: GlyphName
    options: readonly { value: string; title: string }[]
    value: string
    onpick: (value: string) => void
    disabled?: boolean
    testid?: string
  }

  let { label, icon, options, value, onpick, disabled = false, testid }: Props = $props()

  const shown = $derived(options.find((o) => o.value === value)?.title ?? '')
</script>

<Row {...icon ? { icon } : {}} {label} value={shown}>
  {#snippet trailing()}
    <svg class="updown" viewBox="0 0 10 16" aria-hidden="true"><path d="m1.5 5.5 3.5-4 3.5 4 M1.5 10.5l3.5 4 3.5-4" /></svg>
    <select aria-label={label} {value} {disabled} data-testid={testid} onchange={(e) => onpick(e.currentTarget.value)}>
      {#each options as o (o.value)}
        <option value={o.value}>{o.title}</option>
      {/each}
    </select>
  {/snippet}
</Row>

<style>
  .updown {
    flex: none;
    width: 10px;
    height: 16px;
    fill: none;
    stroke: var(--fg-dim);
    stroke-width: 1.6;
    stroke-linecap: round;
    stroke-linejoin: round;
  }

  select {
    position: absolute;
    inset: 0;
    width: 100%;
    height: 100%;
    opacity: 0;
    cursor: pointer;
    font-size: 16px;
  }

  select:disabled {
    cursor: default;
  }
</style>
