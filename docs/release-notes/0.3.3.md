## Proliferate 0.3.3

### Before you update (Windows zip version)

Before you update, keep only one Proliferate window open. If you see "Update to 0.3.3 undone", nothing is lost. Close every Proliferate window, wait half a minute, open Proliferate once, then press Restart to update.

The Microsoft Store version updates by itself. On a Mac, Settings tells you about the new version; download the new `.dmg` below, or run the Terminal line again.

**To install:** Windows: get it free from the Microsoft Store, or download `Proliferate-0.3.3-windows.zip` below, unzip it into its own folder (such as `C:\Proliferate`) and run `Proliferate.exe`. Unzipping over an older version? Close every Proliferate window first and wait half a minute. Windows may not warn you, and an app left open can't save decks anymore. Already did it? Close it, wait, and start it again. Mac: download `Proliferate-0.3.3-mac.dmg`, open it and drag Proliferate into Applications, or install from Terminal: `curl -fsSL https://github.com/cmiles7888/Proliferate/releases/latest/download/install.sh | bash`. Your decks, results and settings are kept.

## In short

- **Give AI rivals your own saved decks.** Pick one for each AI when you set up a game.
- **Fewer games that get stuck.** Conceding, ending your turn or having a creature that must attack no longer locks up the game.
- **You get your chance to respond.** The game stops for board wipes, after blocks, and when you hold a counterspell you can cast.
- **Paying for spells works better.** You can pay life where a card allows it, and Auto no longer spends your last life.
- **Repeat a combo.** Play it three times, then type how many more times you want it.
- **More choices are really yours.** You're asked before your commander leaves for the command zone when it could come back another way.
- **The table is easier to read.** Big hands scroll instead of shrinking, and you can see the other side of a double-faced card.
- **Decks and deck tests are safer.** More deck lists import correctly, and finished test games are kept if the app closes.

## New

- **Your saved decks for AI rivals.** In Play, each AI seat can now use one of your own decks, next to a precon, a random deck or a pasted list.
- **Repeat a combo.** If you do the same round of a combo three times, the table offers to do it again for you, as many times as you type in. It stops when something changes or when an opponent does something. Neither this nor the older "keep repeating?" offer shows up while other spells or abilities are waiting on the stack.
- **Report a bug.** You'll find it in Settings under Data, and in the settings at the table. It puts together a report with your version and what's on the board. Hidden cards and chat are left out. You see all of it before you copy it to Discord or GitHub.

## Games that got stuck or ended wrong

- Conceding or leaving while the game was asking you something could leave you without an end screen. That now ends the game.
- End turn, or conceding, could lock up the game when one of your creatures had to attack.
- In Team battle, the game could lock up when you blocked a creature with menace with only one creature, or when your teammate had a creature that must attack.
- A very big turn, such as dozens of tokens each setting off a trigger, could end the whole game as a draw. Big turns now play out. A loop that never ends is still a draw.
- A game against the AI no longer counts you as conceded when you leave the table for five minutes.
- On Mac, a new game no longer says the port is busy when you start it right after the last one.
- An attack with thousands of tokens no longer runs the game out of memory. With about 6,000 of them it can still take a few minutes, and the game tells you that it's working on it.
- After a subgame from Shahrazad or The Countdown Is at One, the main game goes on normally.

## Your chance to respond

- A board wipe could go through while you held an answer, because the app thought you couldn't pay for it. A wipe, or anything aimed at you, now stops the game when you have something you could use.
- You get a stop after blocks, so you can cast Fog, use a trick on a blocker or use ninjutsu.
- If you hold a counterspell you can cast, you're asked when an opponent casts something it can hit.
- End turn could keep passing into later turns. It now ends when it should, and while it runs the button says Stop passing. E and Esc work too.

## Mana and costs

- You can pay 2 life for Phyrexian mana, and K'rrik's black mana can be paid with life.
- Spells you could pay for were sometimes shown as too expensive, above all with cards that double your mana, with X spells and with costs that go down while you cast. Many more of these are now counted right.
- Auto no longer pays with a land that would kill you, such as City of Brass at 1 life.
- Auto never sacrifices one of your cards for another card's ability, such as a creature for Ashnod's Altar, and never discards one. If you want to pay that way, you pick the card yourself. Auto still uses Treasures.
- At 10 life or less, Auto asks you first when sacrificing something for mana, such as a Treasure, could hurt you.
- When Auto would tap something that hurts you, such as City of Brass, or Shivan Reef for red, it shows what that costs you and waits for you. If mana is paid automatically for you, that's one more tap for such a spell.
- Chromatic Sphere can't be used while you're paying for something. Since the rules update that came with The Hobbit, its ability isn't a mana ability any more. That's the official rule, not a bug. Chromatic Star still works.
- Undo takes back a misclicked land and more kinds of cancelled spells.
- You can back out after tapping a land that hurts you, such as City of Brass, and get the life back.

## Choices, triggers and combat

- The app asks before it sends your commander to the command zone when the card is going to your hand, or when it has its own way back, like Marchesa or Hogaak.
- "Always give this answer" and "Always target" ask you again about drawing cards when your library is nearly empty. Before, the app went on answering by itself, and you could lose by drawing from an empty library.
- You choose the order of your triggers when it matters.
- Some cards, like The Mycosynth Gardens, Aryel and Ruthless Technomancer, can only target what fits the X you choose. You can now use them when something fits an X you can pay, not only X = 0.
- When your own trigger goes on the stack, the game now stops so Strionic Resonator can copy it.
- When a cost needs more creatures or cards than you picked, such as crew or saddle, the app says why and asks again. The exile choice for Baron Helmut Zemo now shows how many black mana symbols each card has.
- Creating many tokens at once is much faster.
- A creature that can block more than one attacker can now do that.
- The block screen counts double strike, poison and commander damage when it warns you about lethal damage.
- The block screen says LETHAL only when the app is sure. If something could still save you, it says "may be lethal".

## Reading the table

- With a very large hand, the cards keep their size and the row scrolls.
- You can read the other side of a double-faced card on the table.
- A card that has lost its abilities, for example under Harbinger of the Seas, no longer shows its old text.
- On a phone, the card you need is in view when you open or reload a game during a payment.
- On a phone with large text, the tour and other dialogs are no longer cut off at the edge.
- Many questions and messages are in plainer words.

## Decks and Deck Lab

- More lists import the right way: different spellings of your commander, set codes in front of a card, and files saved by older text editors.
- Pasted deck lists keep the exact printing when they have set code and card number.
- Saving over a deck can't leave you with an empty file if the PC stops in the middle.
- Two games running at once could lose some triggered abilities, which could change the results of deck tests. That no longer happens. If you tested a deck with more than one game at a time, run the test again.
- If you close the app during a deck test or a tournament, the games that were finished are saved.
- You can open the full report of an older deck test from Past runs.
- Optimize saves exactly the list on screen, and says so when a plan falls short of your goal.

## Starting and updating

- Some Windows PCs showed "Unable to establish loopback connection" and the app didn't open. Proliferate now looks for that problem and starts another way. We could only copy the error here, so if you still see it, please tell us. If your version doesn't open, download the new zip or update in the Microsoft Store.
- The app now opens when your Windows user name has letters your PC's language doesn't use.
- If you click the app's icon again during a game, you go back to that game instead of the Home screen.
- Every volume slider starts at 50% now instead of 100%. After updating, a slider you had turned down stays where it was, and the others go to 50% too.
- If you had added new cards, install them once more after updating.
- A card update could undo card repairs that come with Proliferate. Now they stay.
- Card updates that earlier versions held back by mistake are offered again. The first notice can show a big number, well over 100.

## Rivals and allies

- In Team battle, your AI teammate no longer casts a board wipe like Wrath of God that hurts your team more than the other side.
- Watching the AI play your deck with Strong AI on no longer mixes in pictures of games that never happened.

## Thank you

Many of these started with a player who took the time to write. On GitHub that was MaloSoreau, D-ROUSSEAU, bsukitch5-hub, AlexBM-StackedFarm and pikes01. Thanks also to everybody who wrote on Discord, YouTube and Facebook.

Something not working? Tell us on Discord in #bug-reports (https://discord.gg/Yka6ZMcmhU) or open an issue on GitHub (https://github.com/cmiles7888/Proliferate/issues).
