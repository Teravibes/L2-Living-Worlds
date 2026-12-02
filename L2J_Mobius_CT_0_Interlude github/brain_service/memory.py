"""What the brain remembers: private conversations, the shared chat logs, turn locks and the saved player facts."""
import os
import re
import json
import time
import threading
from collections import defaultdict, deque

conversations = defaultdict(lambda: deque(maxlen=20))  # private whisper memory per (player, bot)

trade_log = deque(maxlen=12)                            # shared global TRADE memory (trade chat is server-wide)

shout_log = deque(maxlen=12)                            # shared global SHOUT (!) memory (shout is server-wide)

# SAY is a proximity/local channel, so its short-term history must NOT be shared across the whole world:
# a conversation in Giran should never leak in as context to a bot reacting in Dion or a hunting zone. Each
# coarse location (the "in <town>" / "near <town>" label Java already sends as X-Location) keeps its own small
# history. The set of location labels is finite (one per town), so this map does not grow unbounded.
say_logs = defaultdict(lambda: deque(maxlen=12))        # per-location SAY memory, keyed by location label

# Private (player, bot) whisper histories are pruned after this much inactivity so the map does not grow
# without bound as players come and go. Persistent player facts live in _memory and are unaffected.
CONVERSATION_TTL_SECONDS = 6 * 3600

_conversation_seen = {}                                 # (player, bot) -> last-access epoch seconds

_conversation_lock = threading.RLock()

# Per-conversation turn locks (FPC-048). Flask serves requests concurrently, so two quick messages from the same
# player to the same bot could otherwise have their model calls finish out of order and append to the shared
# (player, bot) history - or be returned to Java - in the wrong sequence, which is most damaging for trade and
# other state-dependent flows. Holding one lock for the whole turn makes turns for the SAME conversation run start
# to finish one at a time, while different conversations still run fully in parallel. Locks are created on demand
# and pruned alongside their history (same key, same TTL); a Lock for a conversation idle past the TTL is free.
_turn_locks = {}                                        # (player, bot) -> threading.Lock for a whole turn

_turn_locks_lock = threading.Lock()

def turn_lock_for(player, bot):
    """Return the per-(player, bot) lock that serializes a complete conversation turn, creating it on first use."""
    key = (player, bot)
    with _turn_locks_lock:
        lock = _turn_locks.get(key)
        if lock is None:
            lock = threading.Lock()
            _turn_locks[key] = lock
        return lock

# The modes whose turns are keyed by (player, bot) and read/append that conversation's shared history, so a whole
# turn must be serialized (FPC-048). Stateless modes (ITEM, LFP) and shared-channel modes (SAY, SHOUT/SHOUTAMBIENT,
# TRADE/AMBIENT, NOSELL, PARTYEVENT) hold no per-conversation history here and are intentionally left unserialized.
_PRIVATE_TURN_MODES = frozenset({"OFFER", "PARTY", "BUDDY", "BUDDYCHAT", "WHISPER", "FRIEND", "LIVINGTRADE"})

# Persistent memory is mutated and written from Flask request threads; guard the read-modify-write + file
# save so concurrent requests cannot interleave and lose or corrupt a player's facts.
_memory_lock = threading.RLock()

# ===== Persistent lightweight player memory =====
# Player-global on purpose: generated fake-player names are random across server restarts, so tying
# memories to a bot name would orphan most memories after a restart. This makes the server population
# remember useful player habits/preferences.
MEMORY_DIR = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "memory")

MEMORY_FILE = os.path.join(MEMORY_DIR, "fpc_memory.json")

MEMORY_MAX_FACTS_PER_CATEGORY = 18

_memory = {}

# ===== Conversation + local-chat helpers =====

def _prune_conversations(now):
    """Drop private (player, bot) whisper histories that have gone quiet past the TTL. Cheap and opportunistic;
    keeps the conversations map from growing forever as players and bots churn."""
    with _conversation_lock:
        stale = [key for key, seen in _conversation_seen.items() if (now - seen) > CONVERSATION_TTL_SECONDS]
        for key in stale:
            _conversation_seen.pop(key, None)
            conversations.pop(key, None)
    # Drop the matching turn locks too, so that map does not grow without bound either. A conversation idle past
    # the TTL has no turn in flight, so its lock is not held and is safe to discard.
    if stale:
        with _turn_locks_lock:
            for key in stale:
                _turn_locks.pop(key, None)

def conversation_for(player, bot):
    """Return the private whisper history for (player, bot), recording the access time and opportunistically
    pruning long-idle conversations."""
    key = (player, bot)
    now = time.time()
    with _conversation_lock:
        _conversation_seen[key] = now
    _prune_conversations(now)
    return conversations[key]

def _say_key(location):
    """Coarse locality key for SAY history. Uses the location label Java sends (e.g. 'in giran', 'near dion');
    falls back to a single shared bucket only when no location is known."""
    return (location or "").strip().lower() or "_unknown"

# ===== Persistent memory helpers =====

def load_memory():
    """Load player-global memory from disk. Safe when the file/folder does not exist yet."""
    global _memory
    with _memory_lock:
        try:
            with open(MEMORY_FILE, encoding="utf-8") as fh:
                data = json.load(fh)
                _memory = data if isinstance(data, dict) else {}
        except OSError:
            _memory = {}
        except json.JSONDecodeError:
            print("Memory: fpc_memory.json is invalid, starting with empty memory.")
            _memory = {}

def save_memory():
    """Atomically save memory so a crash does not corrupt the file."""
    with _memory_lock:
        try:
            os.makedirs(MEMORY_DIR, exist_ok=True)
            tmp = MEMORY_FILE + ".tmp"
            with open(tmp, "w", encoding="utf-8") as fh:
                json.dump(_memory, fh, ensure_ascii=False, indent=2, sort_keys=True)
            os.replace(tmp, MEMORY_FILE)
        except OSError as e:
            print("Memory save error:", e)

def _player_key(player):
    return (player or "").strip().lower()

def _memory_entry(player):
    key = _player_key(player)
    if not key:
        return None
    entry = _memory.setdefault(key, {
        "player": player,
        "trade": [],
        "party": [],
        "social": [],
    })
    entry["player"] = player
    for category in ("trade", "party", "social"):
        if category not in entry or not isinstance(entry[category], list):
            entry[category] = []
    return entry

def remember_fact(player, category, fact):
    """Remember one useful player-global fact."""
    if category not in ("trade", "party", "social"):
        category = "social"
    fact = (fact or "").strip()
    if not player or not fact:
        return
    if len(fact) > 220:
        fact = fact[:217] + "..."
    with _memory_lock:
        entry = _memory_entry(player)
        if entry is None:
            return
        facts = entry[category]
        # De-dupe exact text while keeping newest timestamp.
        facts = [x for x in facts if (x.get("text") if isinstance(x, dict) else str(x)) != fact]
        facts.append({
            "text": fact,
            "seen": int(time.time()),
        })
        entry[category] = facts[-MEMORY_MAX_FACTS_PER_CATEGORY:]
        save_memory()

def memory_note(player, categories=None, k=8):
    """Small prompt block with useful facts remembered about this player."""
    if not player:
        return ""
    entry = _memory.get(_player_key(player))
    if not entry:
        return ""
    categories = categories or ("trade", "party", "social")
    texts = []
    for category in categories:
        for fact in entry.get(category, [])[-k:]:
            text = fact.get("text", "") if isinstance(fact, dict) else str(fact)
            text = text.strip()
            if text and text not in texts:
                texts.append(text)
    if not texts:
        return ""
    return ("\n\nMemory about this player (use naturally when relevant, do not recite mechanically):\n- "
            + "\n- ".join(texts[-k:]))

def remember_trade_ad(player, ad_text):
    """Extract persistent trade *habits* from public WTB/WTS ads.

    Only stable, generalized habits are persisted. The raw ad text is deliberately NOT stored: it carries the
    price and quantity of one specific post, which is ephemeral per-deal state, not a lasting player trait. This
    memory is player-global (shared by every bot), so persisting a one-time price offer here made it permanent and
    leaked it into unrelated later deals with other phantoms. The live price of an active deal lives instead in the
    per-(player, bot) conversation history and the Java-side deal context, where it expires with the deal.
    """
    text = (ad_text or "").strip()
    low = text.lower()
    if not player or not text:
        return

    wants_to_buy = bool(re.search(r"\b(wtb|buying|b>)\b", low))
    wants_to_sell = bool(re.search(r"\b(wts|selling|s>)\b", low))

    if wants_to_buy and re.search(r"\b(ssd|soulshot\s*d|soulshots\s*d|bssd|bspsd|spsd|spiritshot\s*d)\b", low):
        remember_fact(player, "trade", "Player has looked for D-grade shots in bulk.")
    elif wants_to_buy and re.search(r"\b(ss|soulshot|spiritshot|sps|bsps)\b", low):
        remember_fact(player, "trade", "Player has looked for shots in trade.")
    elif wants_to_buy:
        remember_fact(player, "trade", "Player uses trade chat to buy items.")
    elif wants_to_sell:
        remember_fact(player, "trade", "Player uses trade chat to sell items.")

def remember_from_exchange(player, user_text, reply_text, mode):
    """Extract stable useful memories from a player message + bot reply."""
    if not player:
        return

    user_low = (user_text or "").lower()

    # FPC-069: do NOT derive persistent memory from the model's action tags in the reply. Java authorizes SHOP/MEET/
    # cancel AFTER the model proposes them (FPC-060/061), so a tag like [[MEET:cancel]] or [[MEET:gatekeeper]] may be
    # vetoed and never executed - an unexecuted proposal must not become a lasting fact.
    #
    # FPC-076: an earlier attempt derived a "cancelled/backed out" habit from cancel words in the player's message, but
    # remember_from_exchange runs for PARTY/BUDDY/FRIEND too, with no active-deal context and only substring matching,
    # so "cancel that tp", "not interested in going there", even "don't cancel the party" all persisted a false trade
    # fact. A cancellation is an AUTHORITATIVE trade OUTCOME, not a phrase, so it is not persisted here at all until
    # Java can report the executed outcome back to Python (the typed-protocol work, FPC-058). The habits below are only
    # the safe, phrase-based preferences (meeting place, thanks, AFK, haggling), not deal outcomes.

    # The specific item/price of a closed deal is intentionally NOT written to this player-global memory. That price
    # is per-deal, ephemeral state: it belongs to the active negotiation (Java deal context + this private
    # conversation), not to the player's lasting profile. Persisting it here made an offer permanent and let other
    # phantoms quote a stale, unrelated price on a later deal. The general "haggles" habit below is still recorded.

    if "gatekeeper" in user_low or " gk" in f" {user_low} ":
        remember_fact(player, "trade", "Player often uses gatekeeper as a meeting point.")
    elif "warehouse" in user_low or " wh" in f" {user_low} ":
        remember_fact(player, "trade", "Player often uses warehouse as a meeting point.")
    elif "shop" in user_low or "store" in user_low:
        remember_fact(player, "trade", "Player is okay meeting near shops.")

    if any(x in user_low for x in ("ty", "thanks", "thank you", "nice", "gj", "good job")):
        remember_fact(player, "social", "Player has been friendly/appreciative.")
    if any(x in user_low for x in ("brb", "afk", "bio")):
        remember_fact(player, "party", "Player sometimes goes AFK during party play.")
    if mode in ("WHISPER", "OFFER") and any(x in user_low for x in ("deal", "ok", "okay", "sure", "fine", "sounds good")):
        remember_fact(player, "trade", "Player usually completes trade negotiations normally.")
    if mode in ("WHISPER", "OFFER") and any(x in user_low for x in ("too much", "cheaper", "lower", "discount", "expensive")):
        remember_fact(player, "trade", "Player sometimes haggles trade prices.")
