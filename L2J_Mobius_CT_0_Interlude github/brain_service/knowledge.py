"""The Lineage 2 knowledge base: loading the fact files and finding the facts that fit a message."""
import os
import re
import random

# ===== L2 knowledge base: grounded facts injected into prompts so bots don't invent =====
# Tagged plain-text fact files under knowledge/*.txt. Each non-empty, non-'#' line is:
#   [tag tokens here] The fact text the bot can rely on.
# retrieve() scores facts by how many tag tokens overlap the player's message (a level number in the
# message that falls inside a 'level <lo> <hi>' band gets a small boost) and returns the best few.
# Pure stdlib, no extra deps; when nothing matches it injects nothing, so behavior is unchanged.
KNOWLEDGE_DIR = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "knowledge")

_KB = []  # list of (set(tag_tokens), fact_text)

_KB_LINE_RE = re.compile(r"^\s*\[([^\]]*)\]\s*(.+?)\s*$")

_STOP = {"the", "a", "an", "is", "are", "of", "to", "in", "at", "and", "or", "for", "with", "you",
         "i", "me", "my", "it", "that", "this", "do", "where", "what", "how", "good", "best",
         "should", "go", "level", "lvl", "any", "some", "can", "get"}

# Level/farming intent, matched against the RAW message (several of these words - level, lvl - are stopwords that
# _kb_tokens strips, so they must be detected here, not in the tokenized set). The level-band retrieval path only
# fires when this matches, so an ordinary small number ("need 50 arrows") cannot pull in a hunting zone (FPC-049).
_LEVEL_INTENT_RE = re.compile(
    r"\b(level|lvl|lv|levels|lvls|farm|farming|grind|grinding|xp|exp|hunt|hunting|train|training|leveling|levelling|mob|mobs)\b",
    re.IGNORECASE)

def load_knowledge():
    """(Re)load all knowledge/*.txt fact files into _KB. Safe to call when the folder is missing."""
    _KB.clear()
    try:
        files = sorted(f for f in os.listdir(KNOWLEDGE_DIR) if f.endswith(".txt"))
    except OSError:
        print("Knowledge base: no knowledge/ folder, running without grounded facts.")
        return
    for fn in files:
        try:
            with open(os.path.join(KNOWLEDGE_DIR, fn), encoding="utf-8") as fh:
                for line in fh:
                    line = line.strip()
                    if not line or line.startswith("#"):
                        continue
                    m = _KB_LINE_RE.match(line)
                    if not m:
                        continue
                    tags = {t for t in m.group(1).lower().split() if t}
                    if tags:
                        _KB.append((tags, m.group(2).strip()))
        except OSError:
            continue
    _index_fact_origins()
    print(f"Knowledge base: {len(_KB)} facts from {len(files)} file(s).")

# FPC-049 (teleport origin/destination disambiguation): a gatekeeper fact's tags list its origin town AND every
# destination town, so a query naming a town scored an origin fact and a destination fact almost the same. We parse the
# origin town out of each teleport fact's text ("The gatekeeper in <Origin> (<Name>) can teleport to: ...") once at
# load, drop the generic place-type words so only the town NAME remains, and let retrieve() boost the fact whose origin
# the query names (unless the query is clearly about travelling TO a town). This is a retrieval-side refinement; the
# fuller structured-records migration of the knowledge FILES is still a separate, deferred format decision.
_FACT_ORIGIN = {}  # teleport fact text -> frozenset(origin town-name tokens)

_TELEPORT_ORIGIN_RE = re.compile(r"gatekeeper in (.+?) \(", re.IGNORECASE)

_PLACE_TYPE_WORDS = {"village", "town", "township", "harbor", "castle", "the", "of", "city"}

def _index_fact_origins():
    """(Re)build the teleport origin index from the current _KB. Call after _KB changes."""
    _FACT_ORIGIN.clear()
    for tags, fact in _KB:
        if ("teleport" not in tags) and ("gatekeeper" not in tags):
            continue
        match = _TELEPORT_ORIGIN_RE.search(fact)
        if not match:
            continue
        origin = frozenset(w for w in re.findall(r"[a-z0-9]+", match.group(1).lower())
                           if (w not in _STOP) and (w not in _PLACE_TYPE_WORDS))
        if origin:
            _FACT_ORIGIN[fact] = origin

# A query about travelling TO a place should NOT boost that place's own origin fact (the player wants to leave it, not
# read where it can send them). When this matches, a bare destination town's origin boost is suppressed.
_TO_INTENT_RE = re.compile(r"\b(get to|getting to|go to|going to|travel to|head to|reach|how (?:do|can) i get)\b", re.IGNORECASE)

# FPC-077: directional slot parsers, so a combined "get to giran from dion" is not collapsed into one global to-intent
# that suppresses EVERY origin boost (which lost the stated source). The FROM slot is the town the player is leaving,
# so its origin fact is exactly the right answer and gets the strongest boost; the TO slot is where they want to
# arrive, so that town's own origin fact stays suppressed. Each captures the phrase after the keyword up to the other
# directional keyword or a clause boundary, and is normalized to town-name tokens like the origin index (below).
_FROM_SLOT_RE = re.compile(r"\bfrom\s+(.+?)(?=\s+to\b|\s+towards?\b|[?.,!]|$)", re.IGNORECASE)

_TO_SLOT_RE = re.compile(r"\bto\s+(.+?)(?=\s+from\b|[?.,!]|$)", re.IGNORECASE)

def _slot_town_words(regex, message):
    """Town-name tokens named in a directional slot (after 'from', or after a 'to'), normalized exactly like the origin
    index so they compare against _FACT_ORIGIN: generic place-type words and stop-words dropped. Multiple slots union."""
    out = set()
    for match in regex.finditer(message or ""):
        for word in re.findall(r"[a-z0-9]+", match.group(1).lower()):
            if (word not in _STOP) and (word not in _PLACE_TYPE_WORDS):
                out.add(word)
    return out

def _kb_tokens(text):
    return [w for w in re.findall(r"[a-z0-9]+", (text or "").lower()) if w not in _STOP]

def retrieve(message, k=4, allow=None):
    """Top-k grounded fact texts for the message. A fact is a candidate when its tags overlap the message OR when the
    message names a level that a `[level MIN MAX]` band contains (FPC-049). Without the second path a query like
    "where should I farm at 42?" only matched zones whose band endpoint was literally 42, never a 40-45 zone that
    actually contains 42: that zone shares no lexical token with the query, so it never entered the candidate set and
    the band check (which only ran on facts already selected by overlap) never fired. `allow`, if given, limits
    results to facts whose tag set intersects that category-hint set (e.g. {'item', 'buff'})."""
    # Numbers only matter for retrieval when the message shows level/farming intent (FPC-049 precision fix). Without
    # that, a bare number is a price, a quantity or a duration ("need 50 arrows", "got 20 mins?"), so it is dropped
    # entirely: it must neither pull a hunting zone by lexically matching a band ENDPOINT tag nor drive the band
    # containment path. With intent, digits are kept for both overlap and band matching.
    level_intent = bool(_LEVEL_INTENT_RE.search(message))
    tokens = _kb_tokens(message)
    if not level_intent:
        tokens = [t for t in tokens if not t.isdigit()]
    words = set(tokens)
    if not words:
        return []
    # Plausible character levels named in the query. Interlude caps characters at 80 (a little slack for phrasing),
    # so a larger number (a price, a big quantity) is never a level.
    levels = {int(w) for w in words if w.isdigit() and (1 <= int(w) <= 85)}
    to_intent = bool(_TO_INTENT_RE.search(message))
    # FPC-077: parse the FROM and TO towns separately instead of one global to-intent flag. A "from <town>" phrase
    # names the source the player is leaving (its origin fact is the answer -> strongest boost); a "to <town>" phrase
    # names the destination (its own origin fact is the wrong answer -> stays suppressed). So "get to giran from dion"
    # boosts Dion and suppresses Giran, instead of suppressing both and letting file order pick.
    from_words = _slot_town_words(_FROM_SLOT_RE, message)
    to_words = _slot_town_words(_TO_SLOT_RE, message)
    scored = []
    for tags, fact in _KB:
        if allow and not (tags & allow):
            continue
        overlap = words & tags
        score = len(overlap)
        band_contains_level = False
        if levels and ("level" in tags):
            band = sorted(int(t) for t in tags if t.isdigit())
            if (len(band) >= 2) and any(band[0] <= n <= band[-1] for n in levels):
                band_contains_level = True
                # A band that CONTAINS the asked level is a strong, deterministic match: it outranks a bare lexical
                # token or two so the right hunting zone surfaces even when no other word is shared.
                score += 3
        # FPC-049/FPC-077: when the query names a teleport fact's ORIGIN town, boost that fact so "giran gatekeeper" /
        # "teleport from giran" surfaces the Giran origin fact over one that merely lists Giran among its destinations.
        # A stated FROM town (the source the player is leaving) is the strongest signal; a stated TO town's own origin
        # fact is the wrong answer and stays unboosted; a plain naming boosts unless the query is a bare travel-TO.
        origin = _FACT_ORIGIN.get(fact)
        origin_from = bool(origin and (from_words & origin))
        origin_to = bool(origin and (to_words & origin))
        if origin_from:
            score += 3          # the source town: exactly what a "from <town>" query wants
            origin_match = True
        elif origin_to:
            origin_match = False  # the destination town's own origin fact: not what "to <town>" wants
        elif origin and (words & origin) and not to_intent:
            score += 2          # plain "giran gatekeeper" / "teleport from giran"
            origin_match = True
        else:
            origin_match = False
        if (not overlap) and (not band_contains_level) and not origin_match:
            continue
        scored.append((score, fact))
    scored.sort(key=lambda s: s[0], reverse=True)
    return [f for _, f in scored[:k]]

def knowledge_note(message, k=4, allow=None):
    """A system-prompt block of grounded facts for `message`, or '' when nothing relevant matches."""
    facts = retrieve(message, k, allow)
    if not facts:
        return ""
    return ("\n\nGame facts you can rely on (do not contradict these, and do not invent zones, level "
            "ranges, NPCs, quests or items beyond what you actually know):\n- " + "\n- ".join(facts))

def random_knowledge_note(k=2, allow=None, deny=None, avoid=None):
    """A few RANDOM real facts for a SPONTANEOUS post (an ambient shout/trade line has no player message to match
    against, so retrieve() finds nothing and the bot free-associates). Seeding a couple of real facts gives it
    real zones/items to reference instead of inventing them. `allow`, if given, limits to those categories;
    `deny`, if given, drops any fact carrying one of those tags (e.g. deny={'town'} so a town is never handed to a
    bot as a party/LFM seed). `avoid`, if given, also removes facts containing an exhausted topic word so the
    grounding itself cannot accidentally re-seed a subject that is currently on cooldown."""
    avoid = {str(w).lower() for w in (avoid or ()) if w}
    pool = [fact for tags, fact in _KB
            if (not allow or (tags & allow)) and (not deny or not (tags & deny))
            and (not avoid or not (avoid & set(_kb_tokens(fact))))]
    if not pool:
        return ""
    picks = random.sample(pool, min(k, len(pool)))
    return ("\n\nReal Lineage 2 details you can build your line on (use only real specifics like these; do not "
            "invent zones, mobs or items):\n- " + "\n- ".join(picks))

def farm_spot_for_level(level):
    """A real hunting zone whose level band contains `level`, drawn from the location knowledge (curated +
    generated), or '' when the level is unknown or nothing fits. Lets a bot answer 'what are you farming?'
    with a real, level-appropriate spot instead of inventing one (e.g. 'rats in giran')."""
    try:
        lvl = int(str(level).strip())
    except (TypeError, ValueError):
        return ""
    candidates = []
    for tags, fact in _KB:
        if "location" in tags and "level" in tags:
            band = [int(t) for t in tags if t.isdigit()]
            if (len(band) >= 2) and (min(band) <= lvl <= max(band)):
                candidates.append(fact)
    return random.choice(candidates) if candidates else ""
