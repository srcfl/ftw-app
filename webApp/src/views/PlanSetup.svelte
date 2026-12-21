<!--
  "Turn on the plan": three answers and one button, in a home with a battery
  FTW can control. As the iPhone's PlanSetupView.

  It stands after the devices on their page, and by itself from Settings
  while a battery waits for its plan. The box saves the answers and restarts;
  the model waits for it to come back and says so.
-->
<script lang="ts">
  import { untrack } from 'svelte'
  import { PLAN_WORDS as W, PlanSetup, type Area, type Fuse } from '$lib/state/plan-setup.svelte'
  import Group from '$lib/ui/Group.svelte'
  import Row from '$lib/ui/Row.svelte'
  import SelectRow from '$lib/ui/SelectRow.svelte'

  interface Props {
    plan: PlanSetup
    /** The plan is on, or the owner leaves it for later. */
    done: () => void
  }

  let { plan, done }: Props = $props()

  const areaKey = (a: Area) => `${a.code}/${a.country}/${a.place}`
  const fuseKey = (f: Fuse) => `${f.amps}x${f.phases}`

  const areas = $derived(plan.areas.flat())
  const fuses = PlanSetup.fuses.flat()

  /** A row with no answer yet says so, and has no answer to pick back. */
  function options<T>(all: readonly T[], key: (t: T) => string, chosen: T | null) {
    const list = all.map((t) => ({ value: key(t), title: (t as { label: string }).label }))
    return chosen === null ? [{ value: '', title: W.choose }, ...list] : list
  }

  // Turned on, here or from another phone while this page stood open.
  $effect(() => {
    if (plan.isOn) untrack(done)
  })
</script>

<div class="plan" data-testid="plan-setup">
  <p class="lede">{W.body}</p>

  <Group>
    <SelectRow
      label={W.area}
      value={plan.area ? areaKey(plan.area) : ''}
      options={options(areas, areaKey, plan.area)}
      disabled={plan.turningOn}
      testid="plan-area"
      onpick={(key) => (plan.area = areas.find((a) => areaKey(a) === key) ?? plan.area)}
    />
    <SelectRow
      label={W.fuse}
      value={plan.fuse ? fuseKey(plan.fuse) : ''}
      options={options(fuses, fuseKey, plan.fuse)}
      disabled={plan.turningOn}
      testid="plan-fuse"
      onpick={(key) => (plan.fuse = fuses.find((f) => fuseKey(f) === key) ?? plan.fuse)}
    />
    {#each plan.batteries as battery (battery.id)}
      <!-- With one battery there is nothing to tell apart. -->
      <label class="size ftw-row">
        <span class="name">{plan.batteries.length === 1 ? W.battery : battery.name}</span>
        <input
          type="text"
          inputmode="decimal"
          placeholder={W.sizePlaceholder}
          autocomplete="off"
          disabled={plan.turningOn}
          bind:value={battery.size}
          data-testid="plan-size"
        />
        <span class="unit">{W.kWh}</span>
      </label>
    {/each}
    {#snippet footer()}
      <p>{plan.turningOn ? W.saving : W.contract}</p>
    {/snippet}
  </Group>

  {#if plan.message}<p class="problem" role="alert" data-testid="plan-problem">{plan.message}</p>{/if}

  <Group>
    <Row
      label={plan.turningOn ? W.turningOn : W.turnOn}
      tone="strong"
      disabled={!plan.ready || plan.turningOn}
      onclick={() => void plan.turnOn()}
      testid="plan-turnOn"
    />
    <Row label={W.later} disabled={plan.turningOn} onclick={done} testid="plan-later" />
  </Group>
</div>

<style>
  .plan {
    display: flex;
    flex-direction: column;
    gap: 28px;
    width: 100%;
  }

  .lede {
    padding: 0 16px;
    color: var(--fg-dim);
    line-height: 1.4;
  }

  /* A battery's size on its row, as the iPhone's: the figure at the right,
     its unit after it. */
  .size {
    position: relative;
    display: flex;
    align-items: baseline;
    gap: 8px;
    min-height: 50px;
    padding: 12px 16px;
    font-size: 16px;
    cursor: text;
    --inset: 16px;
  }

  .size .name {
    flex: 1;
    min-width: 0;
    color: var(--fg);
  }

  .size input {
    width: 6ch;
    min-width: 0;
    padding: 0;
    border: 0;
    background: none;
    font: inherit;
    font-family: var(--num);
    font-variant-numeric: tabular-nums;
    text-align: right;
    color: var(--fg);
    outline: none;
  }

  .size input:disabled {
    color: var(--fg-dim);
  }

  .size .unit {
    color: var(--fg-dim);
  }

  .problem {
    padding: 0 16px;
    font-size: 15px;
    line-height: 1.4;
    color: var(--alarm);
  }
</style>
