# Launch links

Replace `https://proliferate.example` with the approved canonical domain before sharing. These tagged URLs identify the referring post only; analytics accepts only the four named UTM values.

| Destination | Tagged URL |
| --- | --- |
| Reddit r/EDH | `https://proliferate.example/?utm_source=reddit&utm_medium=forum&utm_campaign=launch&utm_content=r_edh` |
| MTG Salvation | `https://proliferate.example/?utm_source=mtgsalvation&utm_medium=forum&utm_campaign=launch` |
| Discord community | `https://proliferate.example/?utm_source=discord&utm_medium=community&utm_campaign=launch&utm_content=server` |

Do not put names, email addresses, deck names, or other personal information in UTM values. If no approved PostHog project key is configured, analytics does not load.


## Launch dashboard
Build these panels after a synthetic test reaches the PostHog project (US cloud). Exclude internal QA and staging traffic. Use the page path and utm_source filters on each panel.
- Count page loads by source. A random identifier per document cannot estimate unique people across visits.
- Within a single homepage view, measure $pageview → demo_start → download_click. The header and hero can lead to /download/, which starts a new identifier. Show landing CTA clicks separately from destination download clicks. Never join them as if they were the same person.
- Sum active seconds per page identity before reporting median engaged time by source. The last segment can be lost on sudden close.
- Chart scroll milestones and section views as a percentage of page loads by source.
- Rank cta_click by cta, then chart download_click by day and version. Compare with npm run stats. A release request does not establish installation.
- Show feedback_submit rating distribution and selected wants. Keep comments in the private inbox.
