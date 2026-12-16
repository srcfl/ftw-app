<!--
  Charge now in one place (xorath, 14 Dec 2026): its speed, for how long,
  and whether the home battery helps, chosen before Start. There were two
  "charge now", and the home battery's own started nothing. While Charge now
  runs the same rows change it, each sent at once with its receipt, and the
  button goes back to the plan. The iPhone's ChargeNowSheet.
-->
<script lang="ts">
  import { isHolding } from '$lib/format/car'
  import {
    RESERVE_MAX,
    RESERVE_MIN,
    RESERVE_START,
    UNTIL_STOPPED,
    batteryHint,
    chargeTimes,
    durationText,
    reserveStep,
    runningNote,
    speedRange,
    speedText,
    startNote,
    stepReceipt,
    stepText,
    stepTone,
    tapSends,
    timeText,
    type ChargeOrder,
  } from '$lib/format/car-command'
  import type { Loadpoint } from '$lib/format/ev'
  import { percent } from '$lib/state/status-line'
  import type { CarStore } from '$lib/state/car.svelte'
  import Receipt from '$lib/ui/Receipt.svelte'
  import Switch from '$lib/ui/Switch.svelte'
  import { portal } from '$lib/ui/portal'

  interface Props {
    lp: Loadpoint
    store: CarStore
    /** Only spare solar as the goal's switch shows it: the battery waits while it is on. */
    surplusOnly: boolean
    /** The box reads a home battery. */
    hasBattery: boolean
    /** The box answers: without it nothing here can be sent. */
    reachable: boolean
    now: number
    zone?: string | undefined
    onclose: () => void
  }

  let { lp, store, surplusOnly, hasBattery, reachable, now, zone, onclose }: Props = $props()

  const running = $derived(isHolding(lp))
  const sending = $derived(store.sending('hold') || store.sending('boost'))
  const resting = $derived(sending || !reachable)

  // ---------- speed ----------

  const range = $derived(speedRange(lp))
  /** The slider's amps until the box answers the release. */
  let held = $state<number | null>(null)
  const amps = $derived(held ?? store.speed(lp))
  async function release(value: number) {
    held = value
    await store.setSpeed(lp, value)
    held = null
  }

  // ---------- for how long ----------

  const times = $derived(chargeTimes(lp))
  let durationS = $state<number | null>(null)
  /** A choice before Start; while it runs the new time, sent at once. */
  function choose(value: string) {
    const s = value === '' ? null : Number(value)
    if (running) void store.setTime(lp, s)
    else durationS = s
  }
  /** The time that runs is none of the choices, so it stands first as itself. */
  const RUNNING = 'running'
  const timeNow = $derived(timeText(lp, durationS, zone))
  const timeValue = $derived(running ? (lp.manualExpiresAtMs === undefined ? '' : RUNNING) : String(durationS ?? ''))

  // ---------- the home battery ----------

  let helps = $state(false)
  let reservePct = $state(RESERVE_START)
  const hint = $derived(batteryHint(lp, surplusOnly))
  const blocked = $derived(hint?.blocks === true)
  /** The switch acts on the box rather than on the next Start. */
  const acts = $derived(running || lp.boostActive)
  const helping = $derived(!blocked && (acts ? lp.boostActive : helps))
  function help(on: boolean) {
    // Off here is off for the next Start too.
    helps = on
    if (acts) void store.setHelp(lp, on ? reservePct : null)
  }

  // ---------- Start, and back ----------

  const order = $derived<ChargeOrder>({ amps, durationS, reservePct: hasBattery && helping ? reservePct : null })
  const note = $derived(running ? runningNote(lp, zone) : startNote(order, now, zone))
  /** The receipt of what was changed here: the charge's while it travels, else the battery's. */
  const said = $derived.by(() => {
    const boost = store.standing('boost', lp.id)
    return running && (store.sending('hold') || !boost) ? store.standing('hold', lp.id) : boost
  })

  function start() {
    void (running ? store.startAgain(lp) : store.start(lp, order))
    onclose()
  }
  function back() {
    void store.hold(lp, 'plan')
    onclose()
  }

  // Nothing here means anything without a car on the charger.
  $effect(() => {
    if (!lp.pluggedIn) onclose()
  })

  let sheet = $state<HTMLElement | null>(null)
  $effect(() => {
    const previous = document.activeElement
    sheet?.focus({ preventScroll: true })
    return () => {
      if (previous instanceof HTMLElement && previous.isConnected) previous.focus()
    }
  })
</script>

<svelte:window onkeydown={(e) => { if (e.key === 'Escape') onclose() }} />

<div class="layer" use:portal>
  <div class="backdrop" onclick={onclose} aria-hidden="true"></div>
  <div class="sheet" bind:this={sheet} role="dialog" aria-modal="true" aria-label="Charge now" tabindex="-1" data-testid="charge-sheet">
    <header>
      <h2>Charge now</h2>
      <button type="button" class="close" onclick={onclose}>Close</button>
    </header>

    <div>
      <p class="speed" data-testid="car-speed">{speedText(lp, amps)}</p>
      <div class="slider">
        <span>{range.minA}&nbsp;A</span>
        <input
          type="range"
          min={range.minA}
          max={range.maxA}
          step="1"
          value={amps}
          aria-label="Charging speed"
          aria-valuetext={speedText(lp, amps)}
          disabled={resting}
          oninput={(e) => (held = Number(e.currentTarget.value))}
          onchange={(e) => void release(Number(e.currentTarget.value))}
        />
        <span>{range.maxA}&nbsp;A</span>
      </div>
    </div>

    {#if times.length}
      <label class="row">
        <span>For how long</span>
        <span class="pick">
          <select value={timeValue} disabled={resting} data-testid="charge-time" onchange={(e) => choose(e.currentTarget.value)}>
            {#if timeValue === RUNNING}<option value={RUNNING} hidden>{timeNow}</option>{/if}
            <option value="">{UNTIL_STOPPED}</option>
            {#each times as s (s)}<option value={String(s)}>{durationText(s)}</option>{/each}
          </select>
          <svg viewBox="0 0 10 16" aria-hidden="true"><path d="m1.5 5.5 3.5-3.5 3.5 3.5M1.5 10.5 5 14l3.5-3.5" /></svg>
        </span>
      </label>
    {/if}

    {#if hasBattery}
      <div>
        <label class="row">
          <span>Use the home battery</span>
          <Switch checked={helping} disabled={resting || blocked} data-testid="car-battery" onchange={(e) => help(e.currentTarget.checked)} />
        </label>
        {#if hint}<p class="hint">{hint.text}</p>{/if}
        {#if helping}
          <div class="row">
            <span>{lp.boostActive ? 'Keeps at least' : 'Keep at least'}</span>
            <span class="keep">
              <span class="value">{percent(lp.boostActive ? (lp.boostReservePct ?? reservePct) : reservePct)}</span>
              {#if !lp.boostActive}
                <span class="steps">
                  <button type="button" aria-label="Keep five percent less" disabled={reservePct <= RESERVE_MIN} onclick={() => (reservePct = reserveStep(reservePct, false))}>−</button>
                  <button type="button" aria-label="Keep five percent more" disabled={reservePct >= RESERVE_MAX} onclick={() => (reservePct = reserveStep(reservePct, true))}>+</button>
                </span>
              {/if}
            </span>
          </div>
        {/if}
      </div>
    {/if}

    <Receipt receipt={said ? stepReceipt(said, lp) : null} text={said ? stepText(said, lp) : ''} tone={said ? stepTone(said) : 'working'} hint={note} />

    <!-- Asked again while the car draws nothing: the box takes the same Charge now once more. -->
    {#if !running || tapSends('chargeNow', lp)}
      <button type="button" class="pill ink" disabled={resting} data-testid="charge-start" onclick={start}>{running ? 'Start again' : 'Start'}</button>
    {/if}
    {#if running}
      <button type="button" class="pill" disabled={resting} data-testid="charge-back" onclick={back}>Back to the plan</button>
    {/if}
  </div>
</div>

<style>
  .layer {
    position: relative;
    z-index: var(--z-overlay);
  }

  .backdrop {
    position: fixed;
    inset: 0;
    background: var(--scrim);
    z-index: var(--z-overlay);
  }

  .sheet {
    max-width: 34rem;
    margin-inline: auto;
    position: fixed;
    left: 0;
    right: 0;
    bottom: 0;
    z-index: var(--z-sheet);
    max-height: 92dvh;
    overflow-y: auto;
    overscroll-behavior: contain;
    background: var(--surface);
    border-top: 1px solid var(--line);
    border-radius: var(--radius-lg) var(--radius-lg) 0 0;
    padding: var(--space-3) var(--space-4) calc(var(--space-5) + env(safe-area-inset-bottom, 0px));
    display: flex;
    flex-direction: column;
    gap: 14px;
    outline: none;
  }

  header {
    display: flex;
    align-items: center;
    justify-content: space-between;
    min-height: 44px;
  }

  h2 {
    font-size: 17px;
    font-weight: 600;
  }

  .close {
    min-height: 44px;
    font-size: 16px;
    color: var(--fg-dim);
  }

  .speed {
    font-size: 22px;
    font-weight: 600;
    font-variant-numeric: tabular-nums;
  }

  .slider {
    display: flex;
    align-items: center;
    gap: 10px;
    min-height: 44px;
    font-size: 13px;
    font-variant-numeric: tabular-nums;
    color: var(--fg-dim);
    white-space: nowrap;
  }

  .slider input {
    flex: 1;
    min-width: 0;
    margin: 0;
    accent-color: var(--fg);
  }

  .row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    min-height: 44px;
    font-size: 15px;
    color: var(--fg-dim);
  }

  .pick {
    position: relative;
    display: flex;
    align-items: center;
  }

  .pick select {
    appearance: none;
    min-height: 44px;
    padding: 0 18px 0 8px;
    border: 0;
    background: none;
    color: var(--fg);
    font: inherit;
    font-weight: 600;
    font-variant-numeric: tabular-nums;
    text-align: right;
    text-align-last: right;
    cursor: pointer;
  }

  /* The browser's own list keeps the page's colours. */
  .pick option {
    background: var(--surface-elevated);
    color: var(--fg);
  }

  .pick select:disabled {
    opacity: 0.5;
  }

  .pick svg {
    position: absolute;
    right: 0;
    width: 10px;
    height: 16px;
    fill: none;
    stroke: var(--fg-muted);
    stroke-width: 2;
    stroke-linecap: round;
    stroke-linejoin: round;
    pointer-events: none;
  }

  .hint {
    font-size: 13px;
    color: var(--fg-dim);
  }

  .keep {
    display: flex;
    align-items: center;
    gap: 12px;
  }

  .value {
    font-weight: 600;
    font-variant-numeric: tabular-nums;
    color: var(--fg);
  }

  .steps {
    display: flex;
    border-radius: var(--radius-pill);
    background: var(--surface-raised);
  }

  .steps button {
    width: 46px;
    height: 36px;
    font-size: 18px;
    font-weight: 600;
    color: var(--fg);
  }

  .steps button:disabled {
    color: var(--fg-muted);
  }

  .pill {
    min-height: 50px;
    border-radius: var(--radius-pill);
    background: var(--surface-raised);
    color: var(--fg);
    font-size: 17px;
    font-weight: 600;
  }

  .pill.ink {
    background: var(--fg);
    color: var(--surface);
  }

  .pill:disabled {
    opacity: 0.4;
  }
</style>
