/* Privacy-first, memory-only measurement. No SDK, cookies, autocapture, or replay. */
(() => {
  'use strict';
  const key = document.querySelector('meta[name="ph-key"]')?.content?.trim() || '';
  const feedbackUrl = document.querySelector('meta[name="feedback-url"]')?.content?.trim() || '';
  const endpoint = 'https://us.i.posthog.com/i/v0/e/';   // 2026-12-18: the owner's PostHog project is on US cloud
  const allowedEvents = new Set([
    '$pageview', 'engaged_time', 'scroll_depth', 'cta_click', 'download_click',
    'demo_start', 'demo_step', 'demo_complete', 'video_play', 'sound_on',
    'music_play', 'section_view', 'faq_open', 'outbound_click', 'feedback_submit'
  ]);
  const allowlistedProps = new Set([
    'page', 'utm_source', 'utm_medium', 'utm_campaign', 'utm_content', 'seconds',
    'percent', 'cta', 'os_guess', 'platform', 'version', 'size_mb', 'step',
    'chapter', 'section', 'question', 'href', 'rating', 'wants'
  ]);
  const optoutKey = 'proliferate-analytics-optout';
  const optedOut = () => {
    try { return localStorage.getItem(optoutKey) === '1'; } catch { return false; }
  };
  const privacySignal = () => navigator.doNotTrack === '1' || window.doNotTrack === '1' ||
    navigator.globalPrivacyControl === true;
  let blocked = privacySignal() || optedOut() || !key;
  let distinctId = '';
  let activeSeconds = 0;
  let lastActivity = Date.now();
  let lastTick = lastActivity;
  const seenSections = new Set();
  const sentScroll = new Set();
  // Which site sent the visitor: the other site's address only (e.g. https://www.youtube.com), never the page or search
  // words; '$direct' when there is none or the visitor came from another page of this site.
  const cameFrom = (() => {
    try {
      const u = new URL(document.referrer);
      if (!/^https?:$/.test(u.protocol) || u.origin === location.origin) throw 0;
      return { url: u.origin, domain: u.hostname };
    } catch { return { url: '$direct', domain: '$direct' }; }
  })();
  const page = () => /^\/(features|guide|changelog|feedback|privacy|terms|press|download)?\/?$/.test(location.pathname)?location.pathname:'/404';

  function safeValue(name, value) {
    if (!allowlistedProps.has(name)) return undefined;
    if (name === 'page') return String(value || page()).slice(0, 160);
    if(value==null)return undefined;
    if (name.startsWith('utm_')) return /^[\w.-]{1,100}$/.test(String(value)) ? String(value) : undefined;
    if (name === 'href') {
      try { const u = new URL(value, location.href); return u.origin === location.origin ? u.pathname : u.origin; }
      catch { return undefined; }
    }
    if (name === 'wants') return Array.isArray(value) ? value.filter(v => typeof v === 'string' && v.length < 40).slice(0, 7) : undefined;
    if (typeof value === 'number') return Number.isFinite(value) ? value : undefined;
    if (typeof value === 'boolean') return value;
    if (typeof value === 'string') return value.slice(0, 100);
    return undefined;
  }

  function track(event, properties = {}) {
    if (blocked || !allowedEvents.has(event)) return;
    const props = { page: page(), $current_url: location.origin + page(), $referrer: cameFrom.url, $referring_domain: cameFrom.domain };
    for (const [name, value] of Object.entries(properties)) {
      const safe = safeValue(name, value);
      if (safe !== undefined) props[name] = safe;
    }
    {
      for (const name of ['utm_source', 'utm_medium', 'utm_campaign', 'utm_content']) {
        const safe = safeValue(name, new URLSearchParams(location.search).get(name));
        if (safe !== undefined) props[name] = safe;
      }
    }
    // Explicit JSON capture only; no browser identifiers persist beyond this page.
    fetch(endpoint, {
      method: 'POST', mode: 'cors', credentials: 'omit', keepalive: true,
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ api_key: key, event, properties: { ...props, distinct_id: distinctId } })
    }).catch(() => {});
  }

  function refreshBlockState() {
    blocked = privacySignal() || optedOut() || !key;
  }
  window.siteEvent = (name, props) => track(name, props);
  window.siteAnalytics = {
    setOptOut(value) {
      try { value ? localStorage.setItem(optoutKey, '1') : localStorage.removeItem(optoutKey); } catch {}
      refreshBlockState();
      document.querySelectorAll('[data-analytics-toggle]').forEach(el => {
        el.setAttribute('aria-pressed', String(!blocked));
        el.disabled = !key || privacySignal(); el.textContent = el.disabled ? 'Analytics off' : blocked ? 'Turn on analytics' : 'Turn off analytics';
      });
    },
    isActive: () => !blocked
  };

  document.addEventListener('click', event => {
    const toggle = event.target.closest('[data-analytics-toggle]');
    if (toggle) { window.siteAnalytics.setOptOut(!blocked); return; }
    const cta = event.target.closest('[data-cta]');
    if (cta) {
      const name = cta.dataset.cta.slice(0, 80);
      track('cta_click', { cta: name, os_guess: /windows/i.test(navigator.userAgent) ? 'windows' : 'unknown' });
      if (cta.matches('[data-platform]') && cta.href) track('download_click', {
        platform: cta.dataset.platform, version: cta.dataset.version || '', size_mb: Number(cta.dataset.size || 0)
      });
    }
    const outbound = event.target.closest('[data-outbound]');
    if (outbound) track('outbound_click', { href: outbound.href || outbound.dataset.outbound });
    const faq = event.target.closest('details[data-faq]');
    if (faq && !faq.open) track('faq_open', { question: faq.dataset.faq });
    
  });

  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'hidden' && activeSeconds > 0) track('engaged_time', { seconds: Math.round(activeSeconds) });
    activeSeconds=0;lastTick = Date.now();
  });
  document.addEventListener('pointerdown', () => { lastActivity = Date.now(); }, { passive: true });
  document.addEventListener('keydown', () => { lastActivity = Date.now(); }, { passive: true });
  window.setInterval(() => {
    const now = Date.now();
    if (document.visibilityState === 'visible' && now - lastActivity < 30000) activeSeconds += (now - lastTick) / 1000;
    lastTick = now;
  }, 1000);

  const scrollCheck = () => { lastActivity=Date.now();
    const denominator = document.documentElement.scrollHeight - window.innerHeight;
    const percent = denominator <= 0 ? 100 : Math.round(window.scrollY / denominator * 100);
    for (const mark of [25, 50, 75, 100]) if (percent >= mark && !sentScroll.has(mark)) {
      sentScroll.add(mark); track('scroll_depth', { percent: mark });
    }
  };
  window.addEventListener('scroll', scrollCheck, { passive: true });
  if ('IntersectionObserver' in window) {
    const observer = new IntersectionObserver(entries => entries.forEach(entry => {
      if (entry.isIntersecting && entry.intersectionRatio >= 0.5) {
        const section = entry.target.dataset.section;
        if (section && !seenSections.has(section)) entry.target.timer=setTimeout(()=>{if(!document.hidden){seenSections.add(section);track('section_view',{section});}},1000);
      } else clearTimeout(entry.target.timer);
    }), { threshold: 0.5 });
    document.querySelectorAll('[data-section]').forEach(el => observer.observe(el));
  }

  // Forms never send free text to analytics; only optional HTTPS endpoint receives it.
  document.addEventListener('submit', async event => {
    const form = event.target.closest('form.feedback-form');
    if (!form) return;
    event.preventDefault();
    const status = form.querySelector('[data-feedback-status]');
    const data = new FormData(form);
    const rating = Number(data.get('rating'));
    const wants = data.getAll('wants');
    const comment = String(data.get('comment') || '').trim();
    if (!rating || !wants.length) { status.textContent = 'Choose a rating and at least one topic.'; return; }
    const safeWants = wants.filter(v => ['Table controls','More formats','Better AI','Online','Deck tools','Other'].includes(v));
    if (feedbackUrl && /^https:\/\//i.test(feedbackUrl)) {
      try {
        const response = await fetch(feedbackUrl, { method: 'POST', body: data, mode: 'cors', credentials: 'omit', headers: { Accept: 'application/json' } });
        if (!response.ok) throw new Error('submission failed');
        track('feedback_submit', { rating, wants: safeWants });
        form.reset(); status.textContent = 'Thanks — your feedback was sent.';
      } catch { status.textContent = 'We could not send that. Your answers are still here. Please try again.'; }
    } else {
      const summary = `Rating: ${rating}/5\nTopics: ${safeWants.join(', ')}\nComment: ${comment || '(none)'}`;
      try { await navigator.clipboard.writeText(summary); status.textContent = 'Copied. Your answers are ready to paste.'; }
      catch { status.textContent = 'Clipboard unavailable. Select and copy your answers manually.'; }
    }
  });

  document.querySelectorAll('[data-analytics-toggle]').forEach(el => {
    el.setAttribute('aria-pressed', String(!blocked));
    el.disabled = !key || privacySignal(); el.textContent = el.disabled ? 'Analytics off' : blocked ? 'Turn on analytics' : 'Turn off analytics';
  });
  {
    try { distinctId = crypto.randomUUID(); } catch { distinctId = `anon-${Date.now()}-${Math.random().toString(36).slice(2)}`; }
    track('$pageview');
  }
})();
