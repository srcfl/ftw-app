<!--
  Settings › Appearance: dark, light or the device's own, for this app in
  this browser. Shown at once, no reload.
-->
<script lang="ts">
  import SelectRow from './SelectRow.svelte'
  import { APPEARANCES, setAppearance, storedAppearance, type Appearance } from './appearance'

  let choice = $state<Appearance>(storedAppearance())

  function pick(value: string) {
    choice = value as Appearance
    setAppearance(choice)
  }
</script>

<SelectRow icon="half-circle" label="Appearance" options={APPEARANCES} value={choice} onpick={pick} />
