"""Add (or update) one Forge card script in the deck tester's card database.

Usage (from the MTGsimV2 folder, with the deck tester closed):
    python tools/add-card.py path\\to\\card_name.txt

What it does:
  1. Backs up engine/forge/forge-run/res/cardsfolder/cardsfolder.zip to backups/<date-time>_<card>/ first.
  2. Copies the script to engine/forge/forge-gui/res/cardsfolder/ (the loose source copy; kept if the zip is ever
     rebuilt from the loose files): upcoming/ for a new card, or the card's own folder if Forge already has it.
  3. Writes it into cardsfolder.zip at the same place (the copy the tester actually reads), replacing the older copy.
Get scripts from the official Forge repository (forge-gui/res/cardsfolder/...) when one exists; otherwise write one in
the same format, copying similar cards. If the card's set is not in engine/forge/forge-gui/res/editions/, Forge still
loads it (it puts upcoming cards in a placeholder set), so the deck importer recognises the name either way.
"""
import datetime
import os
import shutil
import sys
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ZIP = os.path.join(ROOT, 'engine', 'forge', 'forge-run', 'res', 'cardsfolder', 'cardsfolder.zip')
LOOSE = os.path.join(ROOT, 'engine', 'forge', 'forge-gui', 'res', 'cardsfolder', 'upcoming')


def main(scripts):
    """Add or update one or more card scripts with a single backup of the zip."""
    cards = []   # (script path, text, name, base, zip entry)
    with zipfile.ZipFile(ZIP) as z:
        names = z.namelist()
    for script in scripts:
        text = open(script, encoding='utf-8').read()
        name = next((l[5:].strip() for l in text.splitlines() if l.startswith('Name:')), None)
        if not name:
            sys.exit(script + ' has no "Name:" line, so it is not a Forge card script.')
        base = os.path.basename(script)
        existing = [n for n in names if n.split('/')[-1] == base]   # a card Forge already has keeps its place
        cards.append((script, text, name, base, existing[0] if existing else 'upcoming/' + base))

    stamp = datetime.datetime.now().strftime('%Y-%m-%d_%H-%M-%S')
    label = os.path.splitext(cards[0][3])[0] + (f'_and_{len(cards) - 1}_more' if len(cards) > 1 else '')
    backup = os.path.join(ROOT, 'backups', stamp + '_' + label)
    os.makedirs(backup, exist_ok=True)
    shutil.copy2(ZIP, backup)
    print('Backed up cardsfolder.zip to', backup)

    for script, text, name, base, entry in cards:
        loose_dir = os.path.join(os.path.dirname(LOOSE), *entry.split('/')[:-1])
        os.makedirs(loose_dir, exist_ok=True)
        loose = os.path.join(loose_dir, base)
        if os.path.exists(loose) and os.path.abspath(script) != os.path.abspath(loose):
            shutil.copy2(loose, backup)   # keep the original loose script too
        if os.path.abspath(script) != os.path.abspath(loose):
            shutil.copy2(script, loose)

    entries = {c[4]: c for c in cards}
    tmp = ZIP + '.tmp'
    replaced = set()
    with zipfile.ZipFile(ZIP) as src, zipfile.ZipFile(tmp, 'w', zipfile.ZIP_DEFLATED, compresslevel=1) as out:
        for item in src.infolist():
            if item.filename in entries:
                replaced.add(item.filename)
                continue
            out.writestr(item, src.read(item.filename))
        for entry, (_, text, _, _, _) in entries.items():
            out.writestr(entry, text.encode('utf-8'))
    os.replace(tmp, ZIP)
    for entry, (_, _, name, _, _) in entries.items():
        print(('Updated ' if entry in replaced else 'Added ') + repr(name) + ' as ' + entry)
    print('Check it: java bridge/Launcher.java check-my-decks --format commander <your deck file>')


if __name__ == '__main__':
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    main(sys.argv[1:])
