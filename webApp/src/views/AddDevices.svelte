<!--
  A paired home with no device yet, as a new box's is: what FTW needs, and
  where it is given. The app adds no device. The box's own page does, on the
  home's network, and so does an assistant the owner has let in. In the
  flow's place on Now, as the iPhone's AddDevices.

  Drawn only for the home's owner, and only once the box has said it reads
  nothing and has known nothing (`HomeStart.addsDevices`): the shell decides,
  this only draws.
-->
<script lang="ts">
  import { BOX_SETUP_PAGE, START_WORDS as W } from '$lib/state/home-start.svelte'
  import { ASSISTANT_URL } from '$views/HelpGroup.svelte'
</script>

<section class="start" aria-labelledby="start-devices-title" data-testid="start-devices">
  <span class="mark" aria-hidden="true">
    <svg viewBox="0 0 32 32">
      <circle cx="16" cy="16" r="2.4" class="dot" />
      <path d="M10.6 10.6a7.6 7.6 0 0 0 0 10.8 M21.4 10.6a7.6 7.6 0 0 1 0 10.8 M6.8 6.8a13 13 0 0 0 0 18.4 M25.2 6.8a13 13 0 0 1 0 18.4" />
    </svg>
  </span>
  <h2 id="start-devices-title">{W.addYourDevices}</h2>
  <p>{W.showsOnceItReads}</p>
  <p>{W.whereAdded}</p>
  <!-- Both open beside the app: the home stays here and asks the box again
       by itself. -->
  <a class="primary" href={BOX_SETUP_PAGE} target="_blank" rel="noopener noreferrer" data-testid="start-page">{W.openBoxPage}</a>
  <a class="quiet" href={ASSISTANT_URL} target="_blank" rel="noopener noreferrer" data-testid="start-assistant">{W.assistant}</a>
</section>

<style>
  /* In the flow's place: the middle of the page, at a width that reads. */
  .start {
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: var(--space-3);
    min-height: min(70vh, 34rem);
    max-width: 30rem;
    margin: 0 auto;
    padding: var(--space-5) var(--space-5);
    text-align: center;
  }

  .mark {
    display: grid;
    place-items: center;
    width: 88px;
    height: 88px;
    margin-bottom: var(--space-2);
    border-radius: 50%;
    color: var(--energy-generation);
    background: color-mix(in srgb, var(--energy-generation) 14%, transparent);
  }

  .mark svg {
    width: 40px;
    height: 40px;
    fill: none;
    stroke: currentColor;
    stroke-width: 1.8;
    stroke-linecap: round;
  }

  .mark .dot {
    fill: currentColor;
    stroke: none;
  }

  h2 {
    font-size: 24px;
    font-weight: 600;
    letter-spacing: -0.02em;
    line-height: 1.15;
    color: var(--fg);
  }

  p {
    color: var(--fg-dim);
    line-height: 1.4;
  }

  .primary {
    display: grid;
    place-items: center;
    align-self: stretch;
    margin-top: var(--space-3);
    min-height: 50px;
    padding: 0 var(--space-5);
    border-radius: var(--radius-md);
    font-weight: 600;
    text-decoration: none;
    color: var(--on-accent);
    background: var(--accent);
  }

  .quiet {
    display: grid;
    place-items: center;
    min-height: 44px;
    padding: 0 var(--space-4);
    text-decoration: none;
    color: var(--fg);
  }
</style>
