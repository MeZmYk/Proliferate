// Proliferate table: one-line keyword reminders for the card details panel (R15 newcomer). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// The texts are Forge's own (engine/forge/forge-game/src/main/java/forge/game/keyword/Keyword.java, the reminder text of
// each keyword), not written by hand. Only keywords whose reminder needs no number, cost or type are listed (Ward {2},
// Protection from red, Equip {1}... are filled in by Forge's own classes on the server and are left out here), plus
// Hexproof's plain form from Hexproof.java. CARDNAME reads "this card". To refresh after a Forge update, regenerate this
// table from Keyword.java with the same rule (skip reminder texts containing "%" or "{n:").

const KW = {
  "aftermath": ["Aftermath", "Cast this spell only from your graveyard. Then exile it."],
  "ascend": ["Ascend", "If you control ten or more permanents, you get the city's blessing for the rest of the game."],
  "banding": ["Banding", "Any creatures with banding, and up to one without, can attack in a band. Bands are blocked as a group. If any creatures with banding you control are blocking or being blocked by a creature, you divide that creature's combat damage, not its controller, among any of the creatures it's being blocked by or is blocking."],
  "bargain": ["Bargain", "You may sacrifice an artifact, enchantment, or token as you cast this spell."],
  "battle cry": ["Battle cry", "Whenever this creature attacks, each other attacking creature gets +1/+0 until end of turn."],
  "bestow": ["Bestow", "If you cast this card for its bestow cost, it's an Aura spell with enchant creature. It becomes a creature again if it's not attached to a creature."],
  "blitz": ["Blitz", "If you cast this spell for its blitz cost, it gains haste and \"When this creature dies, draw a card.\" Sacrifice it at the beginning of the next end step."],
  "cascade": ["Cascade", "When you cast this spell, exile cards from the top of your library until you exile a nonland card whose mana value is less than this spell's mana value. You may cast that spell without paying its mana cost if its mana value is less than this spell's mana value. Then put all cards exiled this way that weren't cast on the bottom of your library in a random order."],
  "changeling": ["Changeling", "This card is every creature type."],
  "choose a background": ["Choose a Background", "You can have a Background as a second commander."],
  "cipher": ["Cipher", "Then you may exile this spell card encoded on a creature you control. Whenever that creature deals combat damage to a player, its controller may cast a copy of the encoded card without paying its mana cost."],
  "companion": ["Companion", "Reveal your companion from outside the game if your deck meets the companion restriction."],
  "compleated": ["Compleated", "This planeswalker enters with two fewer loyalty counters for each Phyrexian mana symbol life was paid for."],
  "conspire": ["Conspire", "As an additional cost to cast this spell, you may tap two untapped creatures you control that each share a color with it. If you do, copy it."],
  "convoke": ["Convoke", "Your creatures can help cast this spell. Each creature you tap while playing this spell reduces its cost by {1} or by one mana of that creature's color."],
  "cumulative upkeep": ["Cumulative upkeep", "At the beginning of your upkeep, put an age counter on this permanent, then sacrifice it unless you pay its upkeep cost for each age counter on it."],
  "dash": ["Dash", "You may cast this spell for its dash cost. If you do, it gains haste, and it's returned from the battlefield to its owner's hand at the beginning of the next end step."],
  "daybound": ["Daybound", "If a player casts no spells during their own turn, it becomes night next turn."],
  "deathtouch": ["Deathtouch", "Any amount of damage this deals to a creature is enough to destroy it."],
  "decayed": ["Decayed", "This creature can't block. When it attacks, sacrifice it at end of combat."],
  "defender": ["Defender", "This creature can't attack."],
  "delve": ["Delve", "As an additional cost to cast this spell, you may exile any number of cards from your graveyard. Each card exiled this way reduces the cost to cast this spell by {1}."],
  "demonstrate": ["Demonstrate", "When you cast this spell, you may copy it. If you do, choose an opponent to also copy it. Players may choose new targets for their copies."],
  "dethrone": ["Dethrone", "Whenever this creature attacks the player with the most life or tied for the most life, put a +1/+1 counter on it."],
  "devoid": ["Devoid", "This card has no color."],
  "disguise": ["Disguise", "You may cast this card face down for {3} as a 2/2 creature with ward {2}. Turn it face up any time for its disguise cost."],
  "disturb": ["Disturb", "You may cast this card from your graveyard transformed for its disturb cost."],
  "doctor's companion": ["Doctor's companion", "You can have two commanders if the other is the Doctor."],
  "double agenda": ["Double agenda", "Start the game with this conspiracy face down in the command zone and secretly choose two different card names. You may turn this conspiracy face up any time and reveal those names."],
  "double strike": ["Double Strike", "This creature deals both first-strike and regular combat damage."],
  "double team": ["Double team", "When this creature attacks, if it's not a token, conjure a duplicate of it into your hand. Then both cards perpetually lose double team."],
  "echo": ["Echo", "At the beginning of your upkeep, if this permanent came under your control since the beginning of your last upkeep, sacrifice it unless you pay its echo cost."],
  "enlist": ["Enlist", "As this creature attacks, you may tap a nonattacking creature you control without summoning sickness. When you do, add its power to this creature’s until end of turn."],
  "entwine": ["Entwine", "Choose both if you pay the entwine cost."],
  "epic": ["Epic", "For the rest of the game, you can't cast spells. At the beginning of each of your upkeeps for the rest of the game, copy this spell except for its epic ability. If the spell has any targets, you may choose new targets for the copy."],
  "escalate": ["Escalate", "Pay this cost for each mode chosen beyond the first."],
  "escape": ["Escape", "You may cast this card from your graveyard for its escape cost."],
  "evoke": ["Evoke", "You may cast this spell for its evoke cost. If you do, it's sacrificed when it enters."],
  "evolve": ["Evolve", "Whenever a creature you control enters, if that creature has greater power or toughness than this creature, put a +1/+1 counter on this creature."],
  "exalted": ["Exalted", "Whenever a creature you control attacks alone, that creature gets +1/+1 until end of turn."],
  "exploit": ["Exploit", "When this creature enters, you may sacrifice a creature."],
  "extort": ["Extort", "Whenever you cast a spell, you may pay {W/B}. If you do, each opponent loses 1 life and you gain that much life."],
  "fear": ["Fear", "This creature can't be blocked except by artifact creatures and/or black creatures."],
  "first strike": ["First Strike", "This creature deals combat damage before creatures without first strike."],
  "flanking": ["Flanking", "Whenever this creature becomes blocked by a creature without flanking, the blocking creature gets -1/-1 until end of turn."],
  "flash": ["Flash", "You may cast this spell any time you could cast an instant."],
  "flashback": ["Flashback", "You may cast this card from your graveyard for its flashback cost. Then exile it."],
  "flying": ["Flying", "This creature can't be blocked except by creatures with flying or reach."],
  "for mirrodin": ["For Mirrodin", "When this Equipment enters, create a 2/2 red Rebel creature token, then attach this to it."],
  "foretell": ["Foretell", "During your turn, you may pay {2} and exile this card from your hand face down. Cast it on a later turn for its foretell cost."],
  "freerunning": ["Freerunning", "You may cast this spell for its freerunning cost if you dealt combat damage to a player this turn with an Assassin or commander."],
  "fuse": ["Fuse", "You may cast one or both halves of this card from your hand."],
  "gravestorm": ["Gravestorm", "When you cast this spell, copy it for each permanent that was put into a graveyard from the battlefield this turn. If the spell has any targets, you may choose new targets for any of the copies."],
  "harmonize": ["Harmonize", "You may cast this card from your graveyard for its harmonize cost. You may tap a creature you control to reduce that cost by {X}, where X is its power. Then exile this spell."],
  "haste": ["Haste", "This creature can attack and {T} as soon as it comes under your control."],
  "haunt": ["Haunt", "When this is put into a graveyard from the battlefield, exile it haunting target creature."],
  "hexproof": ["Hexproof", "This can't be the target of spells or abilities your opponents control."],
  "hidden agenda": ["Hidden agenda", "Start the game with this conspiracy face down in the command zone and secretly choose a card name. You may turn this conspiracy face up any time and reveal that name."],
  "horsemanship": ["Horsemanship", "This creature can't be blocked except by creatures with horsemanship."],
  "improvise": ["Improvise", "Your artifacts can help cast this spell. Each artifact you tap after you're done activating mana abilities pays for {1}."],
  "increment": ["Increment", "Whenever you cast a spell, if the amount of mana you spent is greater than this creature’s power or toughness, put a +1/+1 counter on this creature."],
  "indestructible": ["Indestructible", "Effects that say \"destroy\" don't destroy this."],
  "infect": ["Infect", "This creature deals damage to creatures in the form of -1/-1 counters and to players in the form of poison counters."],
  "ingest": ["Ingest", "Whenever this creature deals combat damage to a player, that player exiles the top card of their library."],
  "intimidate": ["Intimidate", "This creature can't be blocked except by artifact creatures and/or creatures that share a color with it."],
  "job select": ["Job select", "When this Equipment enters, create a 1/1 colorless Hero creature token, then attach this to it."],
  "jump-start": ["Jump-start", "You may cast this card from your graveyard by discarding a card in addition to paying its other costs. Then exile this card."],
  "lifelink": ["Lifelink", "Damage dealt by this creature also causes its controller to gain that much life."],
  "living metal": ["Living metal", "During your turn, this Vehicle is also a creature."],
  "living weapon": ["Living Weapon", "When this Equipment enters, create a 0/0 black Phyrexian Germ creature token, then attach this to it."],
  "madness": ["Madness", "If you discard this card, discard it into exile. When you do, cast it for its madness cost or put it into your graveyard."],
  "megamorph": ["Megamorph", "You may cast this card face down as a 2/2 creature for {3}. Turn it face up any time for its megamorph cost and put a +1/+1 counter on it."],
  "melee": ["Melee", "Whenever this creature attacks, it gets +1/+1 until end of turn for each opponent you attacked this combat."],
  "menace": ["Menace", "This creature can't be blocked except by two or more creatures."],
  "mentor": ["Mentor", "Whenever this creature attacks, put a +1/+1 counter on target attacking creature with lesser power."],
  "miracle": ["Miracle", "You may cast this card for its miracle cost when you draw it if it's the first card you drew this turn."],
  "morph": ["Morph", "You may cast this card face down as a 2/2 creature for {3}. Turn it face up any time for its morph cost."],
  "mutate": ["Mutate", "If you cast this spell for its mutate cost, put it over or under target non-Human creature you own. They mutate into the creature on top plus all abilities from under it."],
  "myriad": ["Myriad", "Whenever this creature attacks, for each opponent other than defending player, you may create a token that's a copy of this creature that's tapped and attacking that player or a planeswalker they control. Exile the tokens at end of combat."],
  "nightbound": ["Nightbound", "If a player casts at least two spells during their own turn, it becomes day next turn."],
  "overload": ["Overload", "You may cast this spell for its overload cost. If you do, change its text by replacing all instances of \"target\" with \"each.\""],
  "paradigm": ["Paradigm", "Then exile this spell. After you first resolve a spell with this name, you may cast a copy of it from exile without paying its mana cost at the beginning of each of your first main phases."],
  "partner": ["Partner", "You can have two commanders if both have partner."],
  "persist": ["Persist", "When this creature dies, if it had no -1/-1 counters on it, return it to the battlefield under its owner's control with a -1/-1 counter on it."],
  "phasing": ["Phasing", "This phases in or out before you untap during each of your untap steps. While it's phased out, it's treated as though it doesn't exist."],
  "prismatic": ["Prismatic", "You may spend mana as though it were mana of any color to cast this spell."],
  "prototype": ["Prototype", "You may cast this spell with different mana cost, color, and size. It keeps its abilities and types."],
  "provoke": ["Provoke", "Whenever this creature attacks, you may have target creature defending player controls untap and block it if able."],
  "prowess": ["Prowess", "Whenever you cast a noncreature spell, this creature gets +1/+1 until end of turn."],
  "ravenous": ["Ravenous", "This creature enters with X +1/+1 counters on it. If X is 5 or more, draw a card when it enters."],
  "reach": ["Reach", "This creature can block creatures with flying."],
  "read ahead": ["Read ahead", "Chapter abilities of this Saga can’t trigger the turn it entered the battlefield unless it has exactly the number of lore counters on it specified in the chapter symbol of that ability."],
  "rebound": ["Rebound", "If you cast this spell from your hand, exile it as it resolves. At the beginning of your next upkeep, you may cast this card from exile without paying its mana cost."],
  "retrace": ["Retrace", "You may cast this card from your graveyard by discarding a land card in addition to paying its other costs."],
  "riot": ["Riot", "This creature enters with your choice of a +1/+1 counter or haste."],
  "shadow": ["Shadow", "This creature can block or be blocked by only creatures with shadow."],
  "shroud": ["Shroud", "This can't be the target of spells or abilities."],
  "skulk": ["Skulk", "This creature can't be blocked by creatures with greater power."],
  "soulbond": ["Soulbond", "You may pair this creature with another unpaired creature when either enters. They remain paired for as long as you control both of them."],
  "space sculptor": ["Space sculptor", "this card divides the battlefield into alpha, beta, and gamma sectors. If a creature isn't assigned to a sector, its controller assigns it to one. Opponents assign first."],
  "spectacle": ["Spectacle", "You may cast this spell for its spectacle cost rather than its mana cost if an opponent lost life this turn."],
  "split second": ["Split second", "As long as this spell is on the stack, players can't cast other spells or activate abilities that aren't mana abilities."],
  "spree": ["Spree", "Choose one or more additional costs."],
  "start your engines": ["Start your engines", "If you have no speed, it starts at 1. It increases once on each of your turns when an opponent loses life. Max speed is 4."],
  "storied": ["Storied", "If you control three or more artifacts, legendaries, and/or Sagas, you have an enduring story for the rest of the game."],
  "storm": ["Storm", "When you cast this spell, copy it for each other spell that was cast before it this turn. You may choose new targets for the copies."],
  "sunburst": ["Sunburst", "This enters with either a +1/+1 or charge counter on it for each color of mana spent to cast it based on whether it's a creature."],
  "surge": ["Surge", "You may cast this spell for its surge cost if you or a teammate has cast another spell this turn."],
  "tiered": ["Tiered", "Choose one additional cost."],
  "training": ["Training", "Whenever this creature attacks with another creature with greater power, put a +1/+1 counter on this creature."],
  "trample": ["Trample", "This creature can deal excess combat damage to the player or planeswalker it's attacking."],
  "umbra armor": ["Umbra armor", "If enchanted permanent would be destroyed, instead remove all damage marked on it and destroy this Aura."],
  "undaunted": ["Undaunted", "This spell costs {1} less to cast for each opponent."],
  "undying": ["Undying", "When this creature dies, if it had no +1/+1 counters on it, return it to the battlefield under its owner's control with a +1/+1 counter on it."],
  "unleash": ["Unleash", "You may have this creature enter with a +1/+1 counter on it. It can't block as long as it has a +1/+1 counter on it."],
  "vigilance": ["Vigilance", "Attacking doesn't cause this creature to tap."],
  "warp": ["Warp", "You may cast this card from your hand for its warp cost. Exile this creature at the beginning of the next end step, then you may cast it from exile on a later turn."],
  "wither": ["Wither", "This deals damage to creatures in the form of -1/-1 counters."],
};

const esc = s => String(s).replace(/[&<>"]/g, ch => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[ch]);

/** The card's plain keywords: Forge's list ("keywords", from the server), else lines of the rules text that are only
 *  keywords ("Flying, vigilance"). Returns [[Name, reminder], ...] in card order, without duplicates. */
export function keywordReminders(c, text = '') {
  const seen = new Set(), out = [];
  const add = k => { const e = KW[String(k || '').trim().toLowerCase()]; if (e && !seen.has(e[0])) { seen.add(e[0]); out.push(e); } };
  if (Array.isArray(c?.keywords) && c.keywords.length) c.keywords.forEach(add);
  else for (const line of String(text || '').split('\n')) {
    const parts = line.replace(/\([^)]*\)/g, '').split(',').map(s => s.trim()).filter(Boolean);
    if (parts.length && parts.every(p => KW[p.toLowerCase()])) parts.forEach(add);
  }
  // the rules text already explains it (reminder text in parentheses): don't say it twice
  const t = String(text || '');
  return out.filter(([, r]) => !t.includes(r.slice(0, 40)));
}

/** HTML for the details panel: one dim line per keyword, or '' when the card has none we can explain. */
export function keywordHtml(c, text) {
  const list = keywordReminders(c, text);
  if (!list.length) return '';
  return `<div class="tw-ins-kw">${list.map(([n, r]) => `<div><b>${esc(n)}</b> ${esc(r)}</div>`).join('')}</div>`;
}
