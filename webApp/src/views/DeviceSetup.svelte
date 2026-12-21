<!--
  A home's devices, opened from the home or from Settings: the box looks for
  devices on the home's network and the owner adds them one at a time, Add,
  Add, done. A device the look did not know is named by hand, inside the
  same page, and by hand is offered at once: nobody waits for a look to name
  a device they know. As the iPhone's DeviceSetupView.

  Its own bar: the page is the plan's once the devices are in and a battery
  waits for its plan.
-->
<script lang="ts">
  import { onMount } from 'svelte'
  import { DEVICE_WORDS as W, DeviceSetup, type Offer } from '$lib/state/device-setup.svelte'
  import { PLAN_WORDS } from '$lib/state/plan-setup.svelte'
  import type { SiteStore } from '$lib/state/site.svelte'
  import Group from '$lib/ui/Group.svelte'
  import PageBar from '$lib/ui/PageBar.svelte'
  import Row from '$lib/ui/Row.svelte'
  import { ASSISTANT_URL } from '$views/HelpGroup.svelte'
  import PlanSetupForm from '$views/PlanSetup.svelte'

  interface Props {
    site: SiteStore
    /** Leave the page for the list it was opened from. */
    back: () => void
    /** The owner is done here, for now: to the home. */
    done: () => void
  }

  let { site, back, done }: Props = $props()

  // One model for as long as the page stands. The page is made anew each
  // time it opens, so a look never outlives the visit that asked for it.
  // svelte-ignore state_referenced_locally
  const model = new DeviceSetup(site)
  onMount(() => {
    if (model.phase === 'starting') void model.start()
    return () => model.stop()
  })

  /** What the owner typed to narrow the catalog. */
  let query = $state('')

  /** The devices are in and a battery waits: the page is the plan's. */
  const planStep = $derived(model.phase === 'done' && model.plan.offered && !model.nothingKnown)
  const busy = $derived(model.phase !== 'offering')
  const note = $derived(model.chosen ? model.note(model.chosen) : null)
  const matches = $derived(model.matching(query))

  const place = (device: { ip: string; port: number }) => (device.port === 502 ? device.ip : `${device.ip}:${device.port}`)

  function maker(offer: Offer): string | null {
    return [offer.maker, offer.model].filter(Boolean).join(' · ') || null
  }

  /** How an offer ended, for its row at the end. */
  function ended(offer: Offer): { word: string; sub: string } {
    const outcome = model.outcomes[offer.id]
    if (outcome?.kind === 'added') {
      return { word: W.added, sub: outcome.reading ? `${offer.address} · ${outcome.reading}` : offer.address }
    }
    return { word: outcome ? W.skipped : '', sub: offer.address }
  }

  function addByHand(): void {
    if (model.confirmManual()) void model.add()
  }

  /** From a list opened beside a look, Back returns to the look. */
  function leaveList(): void {
    if (model.backLooksAgain) void model.start()
    else model.back()
  }
</script>

<div class="devices" data-testid="devices">
  <PageBar title={planStep ? PLAN_WORDS.title : W.title} {back} />

  {#if planStep}
    <PlanSetupForm plan={model.plan} {done} />
  {:else if model.phase === 'starting' || model.phase === 'looking'}
    <div class="looking" role="status" data-testid="devices-looking">
      <span class="ring" aria-hidden="true"></span>
      <h2>{W.looking}</h2>
      <p>{W.lookingTakes}</p>
    </div>
    <!-- By hand is there at once: nobody waits for a look to name a device
         they know. -->
    <Group>
      <Row label={W.addByHand} onclick={() => void model.beginManual()} testid="devices-addByHand" />
    </Group>
  {:else if model.phase === 'offering' || model.phase === 'trying' || model.phase === 'adding' || model.phase === 'skipping'}
    {@const offer = model.current}
    {#if offer}
      <Group title={W.count(model.index + 1, model.offers.length)}>
        <Row label={offer.name} sub={maker(offer)} testid="devices-offer" />
        <!-- An address the owner typed was not found by anyone yet. -->
        <Row label={offer.byHand ? W.address : W.found} value={offer.address} mono />
        {#if model.reading}
          <Row testid="devices-reading"><span class="read">{model.reading}</span></Row>
        {/if}
        {#if offer.canMeasureHome}
          <Row
            label={W.measuresHome}
            sub={W.measuresHomeHint}
            disabled={busy}
            toggle={{ checked: model.measuresHome, onchange: () => (model.measuresHome = !model.measuresHome) }}
            testid="devices-measuresHome"
          />
        {/if}
      </Group>
      {#if model.message}<p class="problem" role="alert" data-testid="devices-problem">{model.message}</p>{/if}
      <Group>
        <Row
          label={model.phase === 'trying' ? W.trying : model.phase === 'adding' ? W.adding : W.add}
          tone="strong"
          disabled={busy}
          onclick={() => void model.add()}
          testid="devices-add"
        />
        {#if offer.byHand}
          <Row label={W.back} disabled={busy} onclick={() => model.back()} testid="devices-back" />
        {:else}
          <Row label={W.skip} disabled={busy} onclick={() => void model.skip()} testid="devices-skip" />
        {/if}
      </Group>
    {/if}
  {:else if model.phase === 'done'}
    <div class="summary" data-testid="devices-summary">
      {#if model.leftAllOut}
        <!-- Found, and every one left out: not "none found". -->
        <h2>{W.noneAdded}</h2>
        <p>{W.noneAddedBody}</p>
      {:else if model.nothingKnown}
        <h2>{W.noneFound}</h2>
        <p>{W.noneFoundBody}</p>
      {:else}
        <h2>{W.setUp}</h2>
      {/if}
    </div>
    <Group>
      <!-- A device left out and then named by hand has its id twice. -->
      {#each model.offers as offer, at (`${at}/${offer.id}`)}
        {@const end = ended(offer)}
        <Row label={offer.name} sub={end.sub} value={end.word} />
      {/each}
      {#each model.alreadySetUp as offer (offer.id)}
        <Row label={offer.name} sub={offer.address} value={W.already} />
      {/each}
    </Group>
    {#if model.unrecognised > 0}
      <div class="unknown">
        <p>{W.moreAnswered(model.unrecognised)}</p>
        <p class="places">{model.unknown.map(place).join('\n')}</p>
      </div>
    {/if}
    {#if model.message}<p class="problem" role="alert" data-testid="devices-problem">{model.message}</p>{/if}
    <Group>
      {#if model.nothingKnown}
        <Row label={W.addDevice} tone="strong" onclick={() => void model.beginManual()} testid="devices-addByHand" />
        <Row label={W.assistant} href={ASSISTANT_URL} testid="devices-assistant" />
        <Row label={W.lookAgain} onclick={() => void model.start()} testid="devices-lookAgain" />
        <Row label={W.goHome} onclick={done} testid="devices-done" />
      {:else}
        <Row label={W.goHome} tone="strong" onclick={done} testid="devices-done" />
        <!-- This page is the one way to add a device, so by hand is always
             inside it: a device the look cannot see is named here. -->
        <Row label={W.addDevice} onclick={() => void model.beginManual()} testid="devices-addByHand" />
      {/if}
    </Group>
  {:else if model.phase === 'choosing'}
    <div class="manual" data-testid="devices-manual">
      {#if model.chosen && note}
        {@const choice = model.chosen}
        <div class="summary">
          <h2>{choice.name}</h2>
          {#if choice.maker}<p>{choice.maker}</p>{/if}
          {#each note.lines as line (line)}<p>{line}</p>{/each}
          {#if choice.readsOnly}<p>{W.readsOnly}</p>{/if}
          {#if choice.setupHint}<p class="hint">{choice.setupHint}</p>{/if}
        </div>
        {@render scanned()}
        <Group>
          <label class="field ftw-row">
            <span class="name">{W.address}</span>
            <input
              type="text"
              inputmode="decimal"
              autocapitalize="off"
              autocomplete="off"
              spellcheck="false"
              placeholder={W.addressPlaceholder}
              value={model.address}
              oninput={(e) => model.editAddress(e.currentTarget.value)}
              data-testid="devices-address"
            />
          </label>
          <label class="field ftw-row">
            <span class="name">{W.port}</span>
            <input
              type="text"
              inputmode="numeric"
              autocomplete="off"
              placeholder={W.portPlaceholder}
              bind:value={model.portText}
              data-testid="devices-port"
            />
            <span class="hint">{choice.catalogID === 'huawei' ? W.portHintHuawei : W.portHint}</span>
            {#if note.otherPort !== null}
              {@const shown = model.portText === String(note.otherPort) ? 502 : note.otherPort}
              <button type="button" class="quiet" onclick={() => model.usePort(shown)} data-testid="devices-otherPort">
                {W.usePort(shown)}
              </button>
            {/if}
          </label>
          <label class="field ftw-row">
            <span class="name">{W.unit}</span>
            <input
              type="text"
              inputmode="numeric"
              autocomplete="off"
              placeholder={W.unitPlaceholder}
              bind:value={model.unitText}
              data-testid="devices-unit"
            />
            <span class="hint">{W.unitHint}</span>
          </label>
        </Group>
        <!-- What is wrong with the form stands over Add. -->
        {#if model.message}<p class="problem" role="alert" data-testid="devices-problem">{model.message}</p>{/if}
        <Group>
          <Row label={W.add} tone="strong" disabled={model.address.trim() === ''} onclick={addByHand} testid="devices-add" />
          <Row label={W.back} onclick={leaveList} testid="devices-back" />
        </Group>
      {:else if model.catalogLoading}
        <p class="wait" role="status">{W.oneMoment}</p>
        <Group>
          <Row label={W.back} onclick={leaveList} testid="devices-back" />
        </Group>
      {:else if model.catalog.length === 0}
        <p class={model.message ? 'problem' : 'wait'} role={model.message ? 'alert' : undefined} data-testid="devices-problem">
          {model.message ?? W.noList}
        </p>
        <Group>
          <Row label={W.assistant} href={ASSISTANT_URL} testid="devices-assistant" />
          <Row label={W.back} onclick={leaveList} testid="devices-back" />
        </Group>
      {:else}
        <div class="summary">
          <h2>{W.whichDevice}</h2>
        </div>
        <Group>
          <label class="field ftw-row">
            <input
              type="search"
              autocapitalize="off"
              autocomplete="off"
              spellcheck="false"
              aria-label={W.search}
              placeholder={W.search}
              bind:value={query}
              data-testid="devices-search"
            />
          </label>
        </Group>
        {@render scanned()}
        <Group>
          {#each matches as choice (choice.id)}
            <Row
              label={choice.name}
              sub={choice.hybrid ? W.hybrid : choice.maker}
              onclick={() => model.pick(choice)}
              testid="devices-driver-{choice.catalogID}"
            />
          {/each}
        </Group>
        <Group>
          <Row label={W.back} onclick={leaveList} testid="devices-back" />
        </Group>
      {/if}
    </div>
  {:else}
    <!-- The box could not look: why, and every way on. -->
    {#if model.message}<p class="problem" role="alert" data-testid="devices-problem">{model.message}</p>{/if}
    <Group>
      <Row label={W.tryAgain} tone="strong" onclick={() => void model.start()} testid="devices-again" />
      <Row label={W.addByHand} onclick={() => void model.beginManual()} testid="devices-addByHand" />
      <Row label={W.assistant} href={ASSISTANT_URL} testid="devices-assistant" />
    </Group>
  {/if}
</div>

<!-- Addresses the look saw and did not recognise, so the owner does not have
     to hunt for one. -->
{#snippet scanned()}
  {#if model.unknown.length > 0}
    <div class="scanned">
      <p>{W.notRecognised}</p>
      <div class="chips">
        {#each model.unknown as device (device.id)}
          <button
            type="button"
            class="chip"
            aria-pressed={model.address === device.ip}
            onclick={() => model.use(device)}
            data-testid="devices-unknown-{device.ip}"
          >
            {place(device)}
          </button>
        {/each}
      </div>
    </div>
  {/if}
{/snippet}

<style>
  .devices,
  .manual {
    display: flex;
    flex-direction: column;
    gap: 28px;
    width: 100%;
  }

  /* The look, in the middle of what the page has: a point of light going
     round a fine ring, as pairing looks for a box. */
  .looking {
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 6px;
    padding: var(--space-6) 16px var(--space-4);
    text-align: center;
  }

  .ring {
    width: 96px;
    height: 96px;
    margin-bottom: var(--space-4);
    border-radius: 50%;
    border: 1px solid var(--line);
    background: conic-gradient(from 0deg, transparent 0 76%, var(--energy-generation) 100%);
    -webkit-mask: radial-gradient(farthest-side, transparent calc(100% - 2px), #000 calc(100% - 1.5px));
    mask: radial-gradient(farthest-side, transparent calc(100% - 2px), #000 calc(100% - 1.5px));
    animation: turn 2.6s linear infinite;
  }

  @keyframes turn {
    to {
      transform: rotate(360deg);
    }
  }

  @media (prefers-reduced-motion: reduce) {
    .ring {
      animation: none;
    }
  }

  h2 {
    font-size: 20px;
    font-weight: 600;
    letter-spacing: -0.01em;
    line-height: 1.2;
    color: var(--fg);
  }

  .looking p,
  .summary p,
  .unknown p,
  .scanned p,
  .wait {
    font-size: 15px;
    line-height: 1.4;
    color: var(--fg-dim);
  }

  .summary,
  .unknown,
  .scanned {
    display: flex;
    flex-direction: column;
    gap: 8px;
    padding: 0 16px;
  }

  .summary .hint {
    font-size: 13px;
  }

  .wait {
    padding: var(--space-5) 16px;
    text-align: center;
  }

  .unknown .places {
    font-family: var(--mono);
    font-size: 13px;
    white-space: pre-line;
    color: var(--fg);
  }

  .read {
    font-weight: 500;
    color: var(--fg);
  }

  .read::before {
    content: '✓';
    margin-right: 8px;
    color: var(--live);
  }

  .problem {
    padding: 0 16px;
    font-size: 15px;
    line-height: 1.4;
    color: var(--alarm);
  }

  /* A field on its card, as the iPhone's form row: its name over it, what
     is usual under it. */
  .field {
    position: relative;
    display: flex;
    flex-direction: column;
    gap: 4px;
    padding: 10px 16px;
    cursor: text;
    --inset: 16px;
  }

  .field .name,
  .field .hint {
    font-size: 13px;
    color: var(--fg-dim);
  }

  .field input {
    width: 100%;
    min-width: 0;
    min-height: 30px;
    padding: 0;
    border: 0;
    background: none;
    font: inherit;
    font-size: 16px;
    color: var(--fg);
    outline: none;
  }

  .field input:not([type='search']) {
    font-family: var(--mono);
    font-weight: 500;
  }

  .quiet {
    align-self: flex-start;
    font-size: 14px;
    color: var(--fg-dim);
    text-decoration: underline;
    text-decoration-color: var(--line);
    text-underline-offset: 3px;
  }

  .chips {
    display: flex;
    gap: 8px;
    overflow-x: auto;
    padding-bottom: 2px;
  }

  .chip {
    flex: none;
    padding: 0 14px;
    border: 1px solid var(--line);
    border-radius: var(--radius-pill);
    font-family: var(--mono);
    font-size: 13px;
    color: var(--fg-dim);
  }

  .chip[aria-pressed='true'] {
    border-color: var(--accent);
    color: var(--fg);
  }
</style>
