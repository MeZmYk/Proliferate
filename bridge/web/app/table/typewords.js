// Forge's type codes ("Card.Blue+Other", "Creature.YouCtrl+tapped") in words. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// They reach the player in costs and questions. The parts we know are translated. A part we don't know becomes "matching":
// "a matching creature" is short and always true, because the server only offers what may be chosen. A code is never shown.

/** Every subtype in Forge's list (res/lists/TypeLists.txt) that is one word; without plane names. */
const SUBTYPES = new Set((`Adventure Advisor Aenar Aetherborn Ajani Alien Ally Aminatou Andorian Android Angel Angrath Antelope Ape Arcane Archer Archon Arlinn Armadillo Army Artificer Arzakon
  Ashiok Assassin Assembly-Worker Astartes Atog Attraction Aura Aurochs Avatar Azra Background Badger Bahamut Bajoran Balloon Barbarian Bard Basilisk Basri Bat Bear Beast
  Beaver Beeble Beholder Berserker Betazoid Bird Bison Blinkmoth Blood Boar Bobblehead Bolas Bolian Book Borg Brikar Bringer Brushwagg C'tan Caitian Calix Camarid Camel
  Capybara Cardassian Caribou Carrier Cartouche Case Cat Cave Centaur Chandra Chimera Chorus Citizen Class Cleric Clown Clue Cockatrice Comet Communicator Construct Coward
  Coyote Crab Crocodile Curse Custodes Cyberman Cyclops Dack Dakkon Dalek Daretti Dauthi Davriel Dellian Demigod Demon Denobulan Desert Deserter Detective Devil Dihada
  Dinosaur Djinn Doctor Dog Domri Dovin Dragon Drake Dreadnought Drix Drone Druid Dryad Dwarf Dyfed Echidna Edosian Efreet Egg El-Aurian Elder Eldrazi Elemental Elephant
  Elf Elk Ellywick Elminster Elspeth Employee Equipment Estrid Eternal Excalbian Eye Faerie Ferengi Feroz Ferret Fish Flagbearer Food Forest Fortification Fox Fractal
  Freyalise Frog Fungus Gamer Gamma Gargoyle Garruk Gate Germ Giant Gideon Giraffe Gith Glimmer Gnoll Gnome Goat Goblin God Gold Golem Gorgon Gorn Graveborn Greensleeves
  Gremlin Griffin Grist Guest Guff Hag Halfling Hamster Harpy Heartwood Hedgehog Hellion Hero Hippo Hippogriff Hirogen Homarid Homunculus Horror Horse Huatli Human Hydra
  Hyena Illusion Illyrian Imp Incarnation Incubator Infinity Inhuman Inkling Inquisitor Insect Island Jace Jackal Jared Jaya Jellyfish Jem'Hadar Jeska Juggernaut Junk Kaito
  Kangaroo Karn Kasmina Kavu Kaya Kelpien Kiora Kirin Kithkin Klingon Knight Kobold Kor Koth Kraken Kree Kwejian Lair Lamia Lammasu Lander Lanthanite Leech Lemur Lesson
  Leviathan Lhurgoyf Licid Liliana Lizard Llama Lobster Locus Lolth Lukka Manticore Map Masticore Medusan Melkotian Mercenary Merfolk Metathran Mindless-One Mine Minion
  Minotaur Minsc Mite Mole Monger Mongoose Monk Monkey Moogle Moonfolk Mordenkainen Mount Mountain Mouse Mutagen Mutant Myr Mystic Na'kuhl Nahiri Narset Nautilus Necron
  Nephilim Nightmare Nightstalker Niko Ninja Nissa Nixilis Noble Noggle Nomad Nymph Ocampa Octopus Officer Ogre Oko Omen Ooze Orb Orc Orgg Orion Otter Ouphe Ox Oyster
  Pangolin Peasant Pegasus Pentavite Performer Pest Phelddagrif Phoenix Phyrexian Pilot Pincher Pirate Plains Plan Planet Plant Platypus Porcupine Possum Power-Plant
  Powerstone Praetor Primarch Prism Processor Q Qu Quintorius Rabbit Raccoon Ral Ranger Rat Rebel Reflection Rhino Rigger Robot Rogue Role Romulan Room Rowan Rune Sable
  Saga Saheeli Salamander Samurai Samut Sand Saproling Sarkhan Satyr Scarecrow Scientist Scion Scorpion Scout Sculpture Seal Serf Serpent Serra Servo Shade Shaman
  Shapeshifter Shard Shark Sheep Shi'ar Shrine Siege Sifa Siren Sivitri Skeleton Skrull Skunk Slith Sliver Sloth Slug Snail Snake Soldier Soltari Sorcerer Sorin Spacecraft
  Spawn Specter Spellshaper Sphere Sphinx Spider Spike Spirit Splinter Sponge Spy Squid Squirrel Starfish Stone Surrakar Survivor Swamp Symbiote Synth Szat Talaxian
  Talosian Tamarian Tamiyo Tasha Teferi Tellarite Tentacle Tetravite Teyo Tezzeret Thalakos Tholian Thomil Thopter Thrull Tibalt Tiefling Tosk Tower Town Toy Trap Treasure
  Treefolk Tribble Trill Trilobite Triskelavite Troll Turtle Tyranid Tyvar Ugin Unicorn Urza Urza's Utrom Vampire Varmint Vau-N'Akat Vedalken Vehicle Vengeance Venser
  Vibranium Villain Vivien Volver Vorta Vraska Vronos Vulcan Wall Walrus Warlock Warrior Weasel Weird Werewolf Whale Will Windgrace Wizard Wolf Wolverine Wombat Worm Worzel
  Wraith Wrenn Wurm Xenagos Xindi Yanggu Yanling Yeti Zariel Zombie Zubera`).split(/\s+/));
const TYPES = new Set('Card Creature Artifact Enchantment Land Permanent Planeswalker Battle Instant Sorcery Kindred Tribal Token Spell Emblem Player Opponent You Ability SpellAbility Activated Triggered Plane Scheme Remembered Targeted TargetedCard Any Static LandAbility Effect Defined Basic Legendary TriggeredCard TriggeredAttacker Contraption'.split(' '));
const NOUN = { SpellAbility: 'spell or ability', Activated: 'activated ability', Triggered: 'triggered ability', Remembered: 'card', Targeted: 'card', TargetedCard: 'card', Any: 'permanent or player',
  Static: 'ability', LandAbility: 'ability', Defined: 'card', Basic: 'basic land', Legendary: 'legendary card', TriggeredCard: 'card', TriggeredAttacker: 'creature' };
const COLORS = new Set('white blue black red green colorless multicolored'.split(' '));
const SUPER = { Basic: 'basic', Snow: 'snow', Legendary: 'legendary', World: 'world', Historic: 'historic' };
const STATE = { token: 'token', untapped: 'untapped', tapped: 'tapped', attacking: 'attacking', blocking: 'blocking', blocked: 'blocked', unblocked: 'unblocked',
  warped: 'warped', enchanted: 'enchanted', equipped: 'equipped', kicked: 'kicked', faceDown: 'face-down', foretold: 'foretold', suspended: 'suspended', modified: 'modified' };
const AFTER = { YouCtrl: 'you control', YouOwn: 'you own', OppCtrl: 'an opponent controls', OppOwn: 'an opponent owns', YouDontCtrl: "you don't control", YouDontOwn: "you don't own",
  ChosenType: 'of the chosen type', ChosenTypes: 'of the chosen types', ChosenColor: 'of the chosen color', WithDifferentNames: 'with different names',
  FromTopGrave: 'from the top of the graveyard' };
const KEYWORDS = new Set('flying trample haste defender vigilance deathtouch lifelink reach menace infect shadow hexproof flash indestructible'.split(' '));
const NUM = { GE: ' or greater', LE: ' or less', EQ: '' };
const PLURAL_BEFORE = /\b(?:two|three|four|five|six|seven|eight|nine|ten|[2-9]|\d\d+|X|all|any number of|one or more|or more) $/i;

/** One part after the dot: [place, words], [-1] = says nothing, null = not known. Places 0 to 5 stand before the noun, 9 after it. */
function part(q, yours) {
  if (q === 'Other' || q === 'StrictlyOther') return [0, 'other'];
  if (STATE[q]) return [1, STATE[q]];
  if (SUPER[q]) return [2, SUPER[q]];
  const color = q === 'MultiColor' ? 'multicolored' : q.toLowerCase();
  if (/^[A-Z]/.test(q) && COLORS.has(color)) return [3, color];
  if (SUBTYPES.has(q)) return [4, q];
  if (TYPES.has(q)) return q === 'Card' || q === 'Permanent' || q === 'Spell' ? [-1] : [5, q.toLowerCase()];
  if (AFTER[q]) return [9, AFTER[q]];
  if (q === 'inZoneBattlefield') return [-1];
  if (q === 'inZoneExile') return [9, 'in exile'];
  if (q === 'inZoneGraveyard') return [9, yours ? 'in your graveyard' : 'in a graveyard'];
  if (q === 'inZoneHand') return [9, yours ? 'in your hand' : 'in hand'];
  let m = /^(?:!|non)(\w+)$/.exec(q);
  if (m) {   // only a plain "not that": "!EnchantedBy" and the like stay unknown
    const p = part(m[1], yours);
    return !p || p[0] < 1 || p[0] > 5 ? null : p[0] === 4 ? [2, 'non-' + p[1]] : [2, 'non' + p[1]];
  }
  if (/^with(out)?(First|Double) Strike$/.test(q)) return [9, q.replace(/^with(out)?/, '$& ').toLowerCase()];
  m = /^with(out)?([A-Z][a-z]+)$/.exec(q);
  if (m && KEYWORDS.has(m[2].toLowerCase())) return [9, `with${m[1] || ''} ${m[2].toLowerCase()}`];
  m = /^(cmc|power|toughness)(GE|LE|EQ)(\d+|X)$/.exec(q);
  if (m) return [9, `with ${m[1] === 'cmc' ? 'mana value' : m[1]} ${m[3]}${NUM[m[2]]}`];
  m = /^withTotal(CMC|Power)(GE|LE|EQ)(\d+|X)$/.exec(q);
  if (m) return [10, `(total ${m[1] === 'CMC' ? 'mana value' : 'power'} ${m[3]}${NUM[m[2]]})`];
  return null;
}
function one(code, many, cards, plural) {
  const named = /[.+]named([^.+;]+)/.exec(code);
  const [base, ...quals] = (named ? code.replace(named[0], '') : code).split(/[.+]/);
  if (base === 'Card' && quals.some(q => q === 'Self' || q === 'StrictlySelf')) return 'this card';
  if (base === 'Card' && quals.length === 1 && /^Triggered(New)?Card$/.test(quals[0])) return 'that card';
  if (base === 'Card' && quals.length === 1 && /^TopGraveyard(Creature)?$/.test(quals[0])) return `the top${/C/.test(quals[0]) ? ' creature' : ''} card${many ? 's' : ''} of the graveyard`;
  if (base === 'Player' && quals.length === 1 && quals[0] === 'Opponent') return many ? 'opponents' : 'opponent';
  const yours = quals.some(q => q === 'YouOwn' || q === 'YouCtrl');
  const words = [];
  let unknown = false;
  if (/^(Remembered|Targeted|Defined|TriggeredCard|TriggeredAttacker)/.test(base)) unknown = true;
  for (const q of quals) { const p = base === 'Card' && q === 'YouCtrl' ? null : part(q, yours); if (!p) unknown = true; else if (p[0] >= 0) words.push(p); }
  if (unknown) words.push([0.5, 'matching']);
  const colors = words.filter(w => w[0] === 3).map(w => w[1]);
  const list = words.filter((w, i) => w[0] !== 3 || words.findIndex(x => x[0] === 3) === i).map(w => w[0] === 3 ? [3, colors.join(' and ')] : w).sort((a, b) => a[0] - b[0]);
  let noun = NOUN[base] || (TYPES.has(base) ? base.toLowerCase() : base);
  // "Eldrazi Scion", "Blood token": after a subtype these follow
  if (SUBTYPES.has(base)) for (const w of list.filter(w => w[0] === 4 || w[1] === 'token')) { list.splice(list.indexOf(w), 1); noun += ' ' + w[1]; }
  if (cards && base !== 'Card') noun += ' card';
  if (many) noun = noun.replace(/[^ ]+$/, plural);
  return [...list.filter(w => w[0] < 9).map(w => w[1]), noun, ...list.filter(w => w[0] >= 9).map(w => w[1]), ...(named ? ['named ' + named[1]] : [])].join(' ');
}
// a name can hold spaces and commas: it is taken whole only when the code goes on after it, else its first word is enough
const QUAL = "[.+](?:named[^.+;\\n]{1,50}?(?=[+;][A-Za-z!])|with(?:out)?(?:First|Double) Strike|" +   // a condition with its own argument: "ControlledBy Player.Other", "counters_GE1 P1P1"
  "\\w*(?:By|Of|With|From|Targeting|counters\\w*|numTargets) (?=[A-Z]\\w*[.+>\\d]|[A-Z][a-z]+[A-Z]|Self\\b)[A-Z][\\w>]*(?:[.+]!?\\w+)*|[!A-Za-z][\\w'-]*)";
const CODES = new RegExp(`\\b[A-Z][A-Za-z'-]*(?:${QUAL})+(?:[;,][A-Z][A-Za-z'-]*(?:${QUAL})*)*( cards?\\b)?`, 'g');
const SPLIT = /[;,](?=[A-Z][A-Za-z'-]*(?:[.+;,]|$))/;
/** One whole code in words; many = the noun in the plural. */
export const typePhrase = (code, many, plural, cards = false) => code.split(SPLIT).map(p => one(p, many, cards, plural)).join(' or ');
/** Every type code in a text, in words. plural = the noun's plural (util.js). */
export function typeCodes(text, plural) {
  return String(text).replace(CODES, (m, card, at, all) => {
    const code = card ? m.slice(0, -card.length) : m;
    if (!code.split(SPLIT).every(p => { const b = p.split(/[.+]/)[0]; return TYPES.has(b) || SUBTYPES.has(b); })) return m;   // "Mr.Foo", "S.H.I.E.L.D."
    const many = card === ' cards' || PLURAL_BEFORE.test(all.slice(0, at));
    return typePhrase(code, many, plural, !!card);
  }).replace(/\b(?:a\(n\)|an?) (this card|that card|the top (?:creature )?cards?)\b/gi, '$1').replace(/\b(?:a\(n\)|an?) other (?!or\b)/gi, 'another ');
}
