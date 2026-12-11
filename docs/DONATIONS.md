# Donations: how to accept small "buy me a coffee" support

Status: research note, retrieved 2026-12-10. Fees and terms change, so check each linked page again before you set anything up.
This is **not legal or tax advice**. It is a summary of public pages, with links.

Context: the app is a free, open-source (GPL-3.0), unofficial fan-made Magic: The Gathering play/testing client. Every feature stays free. Donations are optional tips and never unlock anything.

---

## 1. TL;DR recommendation

| Role | Platform | Why |
|---|---|---|
| **Primary** | **Ko-fi** (free plan) | 0% platform fee on one-time tips. Money goes straight to your own PayPal/Stripe account, with no payout minimum and no waiting. No business needed. The link is a plain URL (`https://ko-fi.com/<name>`) the app can just open. Ko-fi is well known among gaming and fan creators. |
| **Backup / secondary** | **GitHub Sponsors** (personal account) | 0% fee for sponsors paying from personal accounts. Supports both one-time and monthly. It is native to the open-source world: a `.github/FUNDING.yml` adds a "Sponsor" button to the repo. Downsides: needs GitHub approval and 2FA, the first payout is held 60 days, and payouts are monthly. |
| Optional later | Liberapay | 0% platform fee and run as a non-profit. Recurring-only, and donors are capped at $100/week. Good for supporters who prefer it. |

Not recommended for this project: Patreon (10% fee for new creators, built for paywalled perks), Buy Me a Coffee (5% fee where Ko-fi charges 0%), Open Collective (the main open-source host needs an org-owned repo, and self-hosting needs a legal entity), a raw PayPal Donate button or Stripe Payment Link (works, but more setup, fewer protections, and Stripe needs a full merchant account).

---

## 2. Comparison table

Legend: "Proc." = payment-processor fees (PayPal/Stripe/card), which every option charges on top of any platform fee.

| Platform | Platform fee | Processing fees | Payout: method / minimum / timing | One-off / recurring | Business needed? | US tax forms (informational) | Embeddability (desktop app) | OSS / gaming reputation | Fan-content terms |
|---|---|---|---|---|---|---|---|---|---|
| **Ko-fi** | **0% on one-time tips** (free plan). 5% on memberships, monthly tips, shop, commissions. **Ko-fi Gold $12/mo** makes all of these 0% [K1][K2] | PayPal/Stripe charge their normal fees, "usually around 3% + $0.30" [K1] | Paid straight into **your own PayPal or Stripe** account, "No minimum balances, no waiting" [K3] | Both (one-off tips; monthly tips/memberships) [K1][K3] | No (individual) | Ko-fi does not hold funds. PayPal/Stripe issue Form 1099-K if you pass the IRS threshold ($20,000 **and** 200 transactions) [IRS1] | **Plain URL** `ko-fi.com/<name>`. Official floating button and embeddable tip panel for web pages [K4] | Very common with indie game devs, artists, modders (own assessment) | Creator must own the content or have permission [K5]. No ban on fan projects found. You also must stay within PayPal/Stripe acceptable-use rules [K5] |
| **Buy Me a Coffee** | **5%** per transaction, no monthly fee [B1] | Stripe 2.9% + $0.30, +0.5% payout, +1% international, +0.5% subscriptions [B1] | Stripe. First payout after "the first $10" plus moderation review [B2]. Stripe to bank about 3-5 business days [B3] | Both [B1] | No | Stripe issues 1099-K above the IRS threshold [IRS1] | Plain URL `buymeacoffee.com/<name>`. Button/widget generators | Popular with creators and some devs (own assessment) | No fan-content ban found (not exhaustively checked) |
| **GitHub Sponsors** | **0%** from personal accounts. Up to 6% from organization accounts [G1] | Covered by GitHub for personal-account sponsors [G1] | Stripe Connect to a bank in a supported region, or a fiscal host. Stripe Connect pays on the 22nd monthly. **First payment held 60 days** ("probation period") [G3]. ACH/wire only paid in months the balance is at least **$100** [G3] | Both: "one-time or monthly payment amounts" [G1] | No. Individual open-source contributors qualify, but you must apply and be approved, have 2FA on, and live in a supported region [G2] | W-9 (US) or W-8BEN required. GitHub sends a **1099-NEC** if you earn over $600 in a year [G4] | Plain URL `github.com/sponsors/<user>`. `FUNDING.yml` adds a repo "Sponsor" button | **The standard for OSS** | Bans IP-infringing sponsored content and "Misrepresentation or deception" about why you raise funds [G3]. Be explicit that it is unofficial |
| **Patreon** | **10%** for creators publishing after Aug 4, 2025 (older creators keep legacy plans, e.g. 8%) [P1][P2] | Processing, currency conversion and payout fees on top [P1] | Patreon payouts (see [P1]) | Mainly recurring memberships | No | Patreon collects tax info (not verified in this sweep) | Plain URL | Common for creators. Its model is built around paywalled perks | WotC explicitly names Patreon donations as OK **if free access is not affected** [W1] |
| **PayPal Donate button / PayPal.me** | None | US Donate button listed at about **2.89% + $0.49** fixed fee. The excerpt was fragmentary, so check it [PP1]. Personal (friends-and-family) receipts are free domestically, but payments for goods/services are "commercial" [PP2] | Funds sit in your PayPal balance; withdraw to bank | One-off (recurring needs a business setup) | A personal account can make a donation page but can't edit it. Business accounts get more features [PP3] | PayPal issues 1099-K above the IRS threshold [IRS1][PP4] | Plain URL (paypal.me/<name> or a donate link) | Universal, but no "creator" page or community | Must follow PayPal acceptable use. Lower donation rates are for eligible charities [PP3] |
| **Liberapay** | **0%**: "does not take a cut of payments" [L1] | About 3% (Stripe) / 5.1% (PayPal) average [L1] | Money "immediately goes to your Stripe or PayPal account" [L1]. US is "best supported" [L2] | **Recurring only**: "One-time donations aren't properly supported yet" [L1]. Max $100/week per donor [L1] | No. Run by a French non-profit [L1] | Stripe/PayPal 1099-K above the threshold [IRS1] | Plain URL `liberapay.com/<name>` (embeddable widgets exist; not verified in this sweep) | Respected in FOSS circles, small audience | No fan-content ban found |
| **Open Collective** | Collectives are free. Crowdfunding is free with optional donor "Platform Tips", or a 5% Crowdfunding Fee [O1]. **Fiscal host fee is extra** (the host's fee was not listed on the pages checked) | Stripe/PayPal | Through a fiscal host, by expense reimbursement | Both | Hosting yourself needs a legal entity [O1]. Open Source Collective needs an org-owned repo, "not a personal account", and recent activity/usage [O2] | Handled by the host | Plain URL `opencollective.com/<name>` | Well known in OSS (transparent ledger) | Host acceptance criteria apply [O2] |
| **Stripe Payment Links** | None | US domestic cards 2.9% + $0.30 [S1] | Stripe to bank | One-time or subscription [S2]. Customer-chosen amounts: not confirmed on the pages checked | Full Stripe merchant account (identity, bank; business details) | Stripe 1099-K above the threshold [IRS1] | Plain URL + QR code, "no code required" [S2] | Neutral. No discoverability | Stripe prohibited-business list applies |

---

## 3. Why Ko-fi primary, GitHub Sponsors backup

1. **Cost on small tips:** with a $3-$5 tip, Ko-fi (0% + processor) and GitHub Sponsors (0%) leave you the most. BMC takes 5% and Patreon 10% on top of processor fees [K1][B1][G1][P1].
2. **Cash-flow friction:** Ko-fi pays straight into your PayPal/Stripe, with no minimum [K3]. GitHub Sponsors holds the first payment for 60 days, and ACH/wire needs a $100 balance [G3]. BMC needs $10 plus review [B2].
3. **No paywall pressure:** Ko-fi's free tip jar fits WotC's "free means FREE" rule [W1] without nudging you toward member-only perks. Do **not** turn on Ko-fi Shop or memberships with exclusive app content.
4. **Audience fit:** Ko-fi suits gamers and fans. GitHub Sponsors suits developers who find the repo. Offering both covers both audiences.
5. **Backup value:** if Ko-fi, PayPal or Stripe ever restricts the account, GitHub Sponsors uses a separate approval and payout path.

---

## 4. Setup steps (the owner does these later; no accounts created here)

### 4a. Ko-fi (primary)
1. Go to `https://ko-fi.com` and sign up as an individual. Pick a page name, e.g. `ko-fi.com/<yourname>`.
2. Connect a payout method: **PayPal** (personal or business) and/or **Stripe**. Supporters' money lands in that account directly [K3].
3. Leave Ko-fi on the free plan (0% on one-time tips) [K2]. Gold ($12/mo) only pays off once **fee-bearing** sales (memberships/shop) pass about $240/mo.
4. **Do not** set up memberships, shop items, or "supporter-only" posts that unlock app features or card data. Only one-time tips (and optional plain monthly tips with no perks).
5. Page bio: add the WotC unofficial-content disclaimer (Section 7) and "All features are free; tips just support development."
6. Copy the page URL into the app config (see Section 5, `DONATE_URL`).
7. Optional: Ko-fi "Buttons & Graphics" / tip widget for the project website or README [K4].

### 4b. GitHub Sponsors (backup)
1. Enable **2FA** on the GitHub account [G2].
2. Open `https://github.com/sponsors`, choose "Join the waitlist / Get started" for your **personal** account, and check your region is supported [G2].
3. Create a **Stripe Connect** account from the sponsors dashboard. Residence and bank region must match [G2].
4. Submit the **W-9** (US) through the dashboard's tax-forms link [G2][G4].
5. Write a short bio and introduction. Tiers are optional. Allow one-time amounts. Use **no** tier benefits that unlock app features.
6. Click **Request approval** and wait a few days [G2].
7. Add `.github/FUNDING.yml` to the repo:
   ```yaml
   github: [<your-github-username>]
   ko_fi: <your-kofi-name>
   ```
8. Expect the first payout about 60 days after the first sponsorship [G3].

### 4c. Liberapay (optional)
Sign up at `https://liberapay.com`, connect Stripe and/or PayPal, and add `liberapay: <name>` to `FUNDING.yml`.

---

## 5. In-app placement (never block features)

Principles: optional, quiet, dismissible, no nagging, no feature gating, **no telemetry about whether someone donated**, and no in-app payment handling. The app just opens the URL in the system browser.

| Place | What | Behavior |
|---|---|---|
| **Support tab / menu item** ("Help -> Support the project") | Short paragraph + Ko-fi button + GitHub Sponsors button + "Other ways to help" (bug reports, stars, translations) | Always available, never pops up |
| **About page / dialog** | Version, GPL-3.0 notice, WotC Fan Content disclaimer, Scryfall credit, one small "Support development" link | Static |
| **Small dismissible banner** (e.g. thin strip on the home/lobby screen) | One line + "Buy me a coffee" link + `X` | **Show after e.g. 5+ sessions** at most, never during a game. `X` hides it permanently (store `donation_banner_dismissed=true` locally). Never shown again after dismissing, and never repeated per launch |
| Never | Modal pop-ups, countdowns, "donor-only" features, ads in gameplay, disabled buttons until donating | -- |

Implementation sketch (illustrative, not applied to code):
- Config constants: `DONATE_URL = "https://ko-fi.com/<name>"`, `SPONSORS_URL = "https://github.com/sponsors/<user>"`.
- Open with the OS default browser (e.g. Python `webbrowser.open(DONATE_URL)`, Electron `shell.openExternal`, Tauri `opener`). **Allow-list** only these two `https://` URLs. Never build the URL from user input.
- Respect a `--no-donate-prompts` / settings toggle to hide the banner entirely.

---

## 6. Suggested button text

- Primary button: **"Buy me a coffee"** (Ko-fi) / **"Support on Ko-fi"**
- Secondary: **"Sponsor on GitHub"**
- Banner: *"Enjoying the app? It's free and open source. Tips keep it going. [Buy me a coffee] [x]"*
- Support tab blurb: *"This app is free forever. Every feature works without paying. If you'd like to support development, a one-off tip helps. Thank you!"*
- Avoid: "Unlock", "Premium", "Pro", "Supporter edition", or any wording implying Wizards or Scryfall involvement.

---

## 7. Compliance notes (not legal advice)

### Wizards of the Coast Fan Content Policy [W1]
- Fan content must be free to access: "Free means FREE." Wizards also says "You can't require payments, surveys, downloads, subscriptions, or email registration".
- Donations, sponsorships and ad revenue are allowed: the FAQ says donations "on sites like Patreon" are fine if they don't interfere with "the Community's access to your Fan Content."
- You "can't sell or license your Fan Content to any third parties" for compensation.
- **Don't use Wizards' logos or trademarks** (e.g. the MTG logo, mana-symbol branding as an app logo) without written consent. Don't put them on the Ko-fi or Sponsors page either.
- Include the disclaimer (in the About page, Support tab, Ko-fi page, README). Template from the policy:
  > `<App name>` is unofficial Fan Content permitted under the Fan Content Policy. Not approved/endorsed by Wizards. Portions of the materials used are property of Wizards of the Coast. ©Wizards of the Coast LLC.
- Practical rule: donations must buy **nothing**. The app and all its card data/images stay available to everyone without an account or payment.
- Note: the policy covers fan content in general. A full rules-engine play client is a gray area the policy doesn't address directly. Donations don't change that, but keep the app strictly free and non-commercial.

### Scryfall API terms [SF1]
- "You may not 'paywall' access to Scryfall data." If there is an account system, card data must be reachable anonymously or with free accounts. Donations that unlock nothing comply.
- Don't use Scryfall logos or imply Scryfall endorsement. Credit Scryfall as the data source in About.
- Keep following Scryfall's rate limits and caching guidance (see [SF2]); unrelated to donations, but it keeps API access safe.

### Platform terms
- GitHub Sponsors prohibits misrepresenting why you raise funds and IP-infringing content [G3]. State clearly that this is an unofficial, free fan project and that donations support development time.
- Ko-fi: creators must own or have permission for content they post [K5]. Don't upload WotC card art or logos to the Ko-fi page. Use your own screenshots of UI without card art, or a neutral logo.
- PayPal/Stripe acceptable-use rules apply through Ko-fi, BMC and Liberapay [K5].

### US tax (informational)
- Tips to an individual for a non-charity project are generally **taxable income**, not tax-deductible gifts for the donor. Don't call them "tax-deductible."
- Form 1099-K is issued by payment processors only above **$20,000 and 200 transactions** (threshold restored by the OBBB, retroactive) [IRS1]. Processors may still issue one below that.
- GitHub Sponsors: 1099-NEC above $600/yr for US taxpayers. GitHub does not withhold tax [G4].
- Income is reportable whether or not you get a form. Ask a tax professional if amounts become meaningful.

---

## 8. Sources (all retrieved 2026-12-10)

Note: several official pages (Ko-fi help center, PayPal, Scryfall, Patreon help) refused automated fetching (HTTP 403) during this sweep. Those claims rely on the official pages' search-result excerpts and are flagged so you can confirm them in a browser.

- [K1] Ko-fi, "Does Ko-fi take a fee?" https://help.ko-fi.com/hc/en-us/articles/360002506494-Does-Ko-fi-take-a-fee (search excerpt; 403 on direct fetch)
- [K2] Ko-fi, "What is Ko-fi Gold?" https://help.ko-fi.com/hc/en-us/articles/360005506873-What-is-Ko-fi-Gold (search excerpt: 0% service fees for "$12 p/m")
- [K3] Ko-fi, "Ko-fi Memberships and Membership Tiers" https://help.ko-fi.com/hc/en-us/articles/4402945994001 (search excerpt)
- [K4] Ko-fi, "Ko-fi tip widget" https://help.ko-fi.com/hc/en-us/articles/360018381678
- [K5] Ko-fi, Copyright Guidelines https://help.ko-fi.com/hc/en-us/articles/10598202486429-Copyright-Guidelines ; Content Guidelines https://help.ko-fi.com/hc/en-us/articles/360007937553
- [B1] Buy Me a Coffee, "How to calculate charges on your payment" https://help.buymeacoffee.com/en/articles/8105744-how-to-calculate-charges-on-your-payment
- [B2] Buy Me a Coffee, FAQ https://help.buymeacoffee.com/en/articles/4539170-frequently-asked-questions
- [B3] Buy Me a Coffee, payouts via Stripe Express https://help.buymeacoffee.com/en/articles/9770774-understanding-your-payouts-on-buy-me-a-coffee-through-stripe-express (search excerpt)
- [G1] GitHub Docs, "About GitHub Sponsors" https://docs.github.com/en/sponsors/getting-started-with-github-sponsors/about-github-sponsors
- [G2] GitHub Docs, "Setting up GitHub Sponsors for your personal account" https://docs.github.com/en/sponsors/receiving-sponsorships-through-github-sponsors/setting-up-github-sponsors-for-your-personal-account
- [G3] GitHub, "GitHub Sponsors Additional Terms" https://docs.github.com/en/site-policy/github-terms/github-sponsors-additional-terms
- [G4] GitHub Docs, "Tax information for GitHub Sponsors" https://docs.github.com/en/sponsors/receiving-sponsorships-through-github-sponsors/tax-information-for-github-sponsors (search excerpt)
- [P1] Patreon, Pricing https://www.patreon.com/pricing ; Creator fees overview https://support.patreon.com/hc/en-us/articles/11111747095181-Creator-fees-overview (403 on direct fetch)
- [P2] Patreon, "A standard platform fee for new creators, effective after August 4, 2025" https://support.patreon.com/hc/en-us/articles/36426991446797 (search excerpt)
- [PP1] PayPal, Consumer fees (US) https://www.paypal.com/us/digital-wallet/paypal-consumer-fees (search excerpt; "Last Updated: May 19, 2026"; 403 on direct fetch)
- [PP2] PayPal, Consumer fees https://www.paypal.com/us/webapps/mpp/paypal-fees (search excerpt)
- [PP3] PayPal, Donate buttons https://www.paypal.com/donate/buttons (search excerpt)
- [PP4] PayPal, "Current Form 1099-K Reporting Thresholds" https://www.paypal.com/us/cshelp/article/current-form-1099-k-reporting-thresholds-help1131
- [L1] Liberapay FAQ https://liberapay.com/about/faq
- [L2] Liberapay, Global https://liberapay.com/about/global
- [O1] Open Collective, Pricing https://opencollective.com/pricing (new plan model from March 2026)
- [O2] Open Source Collective, Acceptance criteria https://docs.oscollective.org/getting-started/acceptance-criteria
- [S1] Stripe, Pricing https://stripe.com/pricing
- [S2] Stripe, Payment Links https://stripe.com/payments/payment-links
- [W1] Wizards of the Coast, Fan Content Policy https://company.wizards.com/en/legal/fancontentpolicy
- [SF1] Scryfall, API Documentation (Use of Scryfall Data) https://scryfall.com/docs/api (search excerpt; 403 on direct fetch)
- [SF2] Scryfall, Rate Limits https://scryfall.com/docs/api/rate-limits
- [IRS1] IRS, "IRS issues FAQs on Form 1099-K threshold under the One, Big, Beautiful Bill; dollar limit reverts to $20,000" https://www.irs.gov/newsroom/irs-issues-faqs-on-form-1099-k-threshold-under-the-one-big-beautiful-bill-dollar-limit-reverts-to-20000

### Items to re-verify in a browser before going live
- Ko-fi free-plan 0% on one-time tips and Gold price ($12/mo) [K1][K2]
- PayPal US Donate-button rate (2.89% + $0.49 seen in a fragmentary excerpt) [PP1]
- Whether Stripe Payment Links supports "customer chooses amount" (not confirmed here)
- Open Source Collective's current host-fee percentage (not on pages checked)
- Liberapay embeddable widgets and the BMC widget generator (not verified here)
