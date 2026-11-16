"""What a reply may contain: the guardrail filters, the public chat quality gates and the per mode output rules."""
import re
import time
import threading

from . import diagnostics
from . import knowledge

# Replies that mean the bot broke character / leaked the system; drop them to silence.
_BANNED = (
    "as an ai", "as a ai", "i am an ai", "i'm an ai", "im an ai", "an ai language", "language model",
    "as a language model", "as a bot", "i am a bot", "i'm a bot", "im a bot", "chatbot", "openai",
    "deepseek", "i cannot assist", "i can't assist", "i cannot help with", "i can not", "system prompt",
    "these instructions", "my instructions",
)

_URL_RE = re.compile(r"\b(?:https?://|www\.)\S+", re.IGNORECASE)

_EMAIL_RE = re.compile(r"\b[\w.+-]+@[\w-]+\.[\w.-]+\b")

_HTML_TAG_RE = re.compile(r"</?\s*[a-z][a-z0-9]*\s*/?>", re.IGNORECASE)

# A leading "handle:" prefix - the model copying the "Name: message" chat-log format we feed it as context and
# inventing a fake username in front of its line (e.g. "vamp_wanted: wts ...").
_HANDLE_PREFIX_RE = re.compile(r"^\s*([A-Za-z][A-Za-z0-9_]{1,15})\s*:\s+")

# Real trade/chat prefixes a player might actually type before a colon - never stripped.
_KEEP_PREFIXES = {"wts", "wtb", "wtt", "wtc", "pc", "lf", "lfm", "lfp", "lfg", "b", "s", "cc", "note", "psa"}

def strip_fake_handle(text, own_name=None):
    """Remove a fabricated leading 'username:' the model copied from the chat-log context. Keeps genuine trade
    prefixes (wts:, wtb:, pc:, ...); only strips a name-looking handle (has a digit/underscore, or is capitalised
    like a nick), so ordinary lines are untouched. The answering bot's own name is always stripped, in any case:
    "zephdil: [[MEET:cancel]]" otherwise reached the player as "zephdil:" once Java removed the tag. `own_name`
    defaults to the bot of the current request."""
    if own_name is None:
        own_name = getattr(diagnostics._diag, "own_name", None)
    if own_name:
        own = re.match(r"^\s*" + re.escape(own_name) + r"\s*:\s*", text or "", re.IGNORECASE)
        if own:
            return text[own.end():]
    match = _HANDLE_PREFIX_RE.match(text or "")
    if not match:
        return text
    handle = match.group(1)
    if handle.lower() in _KEEP_PREFIXES:
        return text
    if ("_" in handle) or any(c.isdigit() for c in handle) or handle[0].isupper():
        return text[match.end():]
    return text

# Prompt scaffolding, when it leaks, shows up as an instruction-style heading at the start of a line
# ("YOUR PERSONALITY:", "World Facts:", "Memory about this player:", "SYSTEM:") or as a phrase copied
# straight out of the constitution. These are structural signals, so they catch novel leaks the fixed
# blacklist never listed. The heading set is curated so ordinary in-game chat lines are not caught.
_LEAK_HEADING_RE = re.compile(
    r"(?im)^\s*(?:your\s+)?(?:personality|world\s+facts?|system(?:\s+prompt)?|instructions?|"
    r"rules?|memory\b[^\n:]*|guidelines?|persona|role\s*play|constitution)\s*:")

_LEAK_PHRASES = (
    "real human player",
    "stay in character",
    "action tag",
    "reply with one",
    "one short line",
    "under 15 words",
    "do not add any tag",
    "never roleplay",
    "do not roleplay",
    "the five playable races",
)

def looks_like_leaked_prompt(text):
    """True when a reply carries prompt/instruction scaffolding that must never reach game chat."""
    low = (text or "").lower()
    if any(p in low for p in _LEAK_PHRASES):
        return True
    return bool(_LEAK_HEADING_RE.search(text or ""))

def sanitize(text):
    """Last-line guardrail on a player-visible reply: drop out-of-character / leaked replies and strip
    real-world contact info, HTML-ish junk, and obvious formatting garbage. Returns '' if nothing safe remains."""
    t = (text or "").strip().strip('"').strip()
    if not t:
        return ""

    # Drop a fabricated "handle:" prefix the model copied from the "Name: message" chat-log context.
    t = strip_fake_handle(t).strip()
    if not t:
        return ""

    # Ollama/local models sometimes emit HTML-ish fragments like </br>; never let those reach game chat.
    t = _HTML_TAG_RE.sub("", t)
    t = t.replace("&lt;", "").replace("&gt;", "").replace("&amp;", "&")

    # Roleplay/markdown emphasis markers (*waves*, **bold**, `code`) are never valid Interlude chat. Strip them so a
    # corrupted item name like "Saber*Artisans Sword" cannot reach players with the marker embedded (FPC-043).
    t = t.replace("*", " ").replace("`", " ")

    low = t.lower()
    if any(b in low for b in _BANNED):
        return ""
    # Positive/structural leak check: drop the whole reply if it carries prompt scaffolding, rather than
    # trying to strip fragments out of it (a partially-leaked instruction is not worth showing).
    if looks_like_leaked_prompt(t):
        return ""
    if any(b in low for b in ("said publicly", "i wouldn't pm", "i would pm", "trade chat sees", "parentheses", "stage direction")):
        return ""

    # Word-bounded so "golden"/"silverware"/"coppermine"-type words in normal gear chat aren't false-flagged.
    if re.search(r"\b\d+\s*g\b", low) or re.search(r"\b(gold|silver|copper|gp)\b", low):
        return ""

    if any(b in low for b in ("worn out", "durability", "low condition", "high condition", "needs repair", "repair cost")):
        return ""

    t = _URL_RE.sub("", t)
    t = _EMAIL_RE.sub("", t)

    # Normalize whitespace after stripping tags/URLs.
    t = re.sub(r"[ \t\r\f\v]+", " ", t)
    t = re.sub(r"\n{3,}", "\n\n", t)
    return t.strip()

_TRAILING_PASS_RE = re.compile(r"[\s.…]*\bpass\b[\s.!]*$", re.IGNORECASE)

def clean_reply(text):
    # The model can opt out of speaking; treat those as silence so the bot stays quiet.
    t = (text or "").strip().strip('"').strip()
    if t.lower().strip(".!:-") in ("", "pass", "skip", "none", "no reply"):
        return ""
    # The model sometimes tacks the silence sentinel onto the END of a real line ("...got ganked... pass").
    # "pass" is a reserved opt-out here, not something to broadcast, so drop a dangling trailing one.
    t = _TRAILING_PASS_RE.sub("", t).strip()
    if not t:
        return ""
    return t

# ===== Public-chat topic lifecycle + deterministic quality gates =====
# A reply-chain depth only limits one causal chain. It does NOT stop a fresh ambient tick 30 seconds later from
# reviving the same subject, which is how a "windwalks" thread can still last for minutes even with a depth cap.
# The brain therefore owns a small shared-channel topic lifecycle as well: once a word dominates the recent log it
# becomes exhausted for several minutes. While exhausted, old lines about it are removed from model context, new
# bot-to-bot replies about it are suppressed, and ambient grounding avoids it. Real players are never silenced by
# this state: a human can bring any topic back and gets a direct reply; the cooldown only governs autonomous/bot chat.

# Common chat/filler words that must never count as "the topic" or as substance.
_STOPWORDS = frozenset((
    "the", "a", "an", "and", "or", "but", "is", "am", "are", "was", "were", "be", "been", "being", "to", "of",
    "in", "on", "at", "for", "with", "from", "by", "as", "it", "its", "this", "that", "these", "those", "i",
    "you", "u", "ur", "me", "my", "we", "he", "she", "they", "them", "his", "her", "our", "your", "yo", "so",
    "if", "then", "than", "too", "very", "just", "not", "no", "yes", "yeah", "yea", "yep", "nah", "ok", "okay",
    "k", "kk", "lol", "lmao", "lmfao", "haha", "hehe", "xd", "true", "same", "nice", "cool", "sup",
    "hey", "hi", "hello", "gg", "ty", "np", "gl", "hf", "gj", "pls", "plz", "pst", "wanna", "gonna", "got",
    "get", "gets", "do", "does", "did", "can", "cant", "cannot", "will", "wont", "im", "ive", "dont", "doesnt",
    "what", "whats", "when", "where", "who", "why", "how", "any", "some", "all", "one", "more", "less", "man",
    "bro", "dude", "mate", "guys", "guy", "here", "there", "now", "still", "like", "about", "right", "real",
    "much", "well", "up", "out", "off", "down", "over", "again", "lil", "bit", "someone", "anyone", "everyone",
))

_WORD_RE = re.compile(r"[a-z]+")

# Words that carry content in a sentence but are too generic to become a CHANNEL TOPIC. Without this separate set,
# a busy trade channel can accidentally put "adena"/"wts" on cooldown simply because normal ads all contain them.
_TOPIC_STOPWORDS = _STOPWORDS | frozenset({
    "adena", "price", "prices", "cheap", "item", "items", "wts", "wtb", "wtt", "sell", "selling", "sold",
    "buy", "buying", "party", "lfm", "lfp", "lfg", "pst", "support", "mobs", "mob", "farm", "farming",
    "grind", "grinding", "hunt", "hunting", "exp", "xp",
})

_TOPIC_COOLDOWN_SECONDS = 4 * 60

_topic_cooldowns = {"SHOUT": {}, "TRADE": {}}  # channel -> {content-word: expires_epoch}

_topic_lock = threading.Lock()

# Guards the shared SHOUT/TRADE rolling deques. Shared-channel modes are intentionally NOT turn-locked (FPC-048),
# so several requests mutate shout_log/trade_log at once. The cooldown purge below rewrites a whole deque
# (clear + extend), which is two steps: without this lock a concurrent append could be lost or a reader could
# iterate a half-emptied deque (a "deque mutated during iteration" error). Every snapshot, purge and append of
# those two deques takes this lock; it is only ever held for a handful of deque ops, never across an LLM call.
_log_lock = threading.Lock()


def _snapshot(log):
    """A stable list copy of a shared rolling deque, taken under _log_lock so it never races a concurrent purge."""
    with _log_lock:
        return list(log)

# These are deliberately conservative: only obviously direct "party/LFM -> town" formulations are rejected. A
# human may still say anything; this only validates autonomous/bot-generated SHOUT lines. The prompt/KB already
# handles the broader distinction, while this catches the concrete nonsense that triggered the report.
_TOWN_TARGET = (r"(?:talking\s+island|hunters?'?\s+village|dark\s+elf\s+village|elven\s+village|"
                r"dwarven\s+village|orc\s+village|giran|dion|aden|gludio|gludin|oren|heine|rune|goddard|schuttgart)")

_LFM_TOWN_AT_END_RE = re.compile(
    rf"\b(?:lfm|lfp|lfg)\b(?:\s+(?:\d+|more|dd|dps|tank|healer|buffer|support|nuker|archer|dagger|warrior|melee|for|at|in))*"
    rf"\s+{_TOWN_TARGET}\b(?:\s+(?:pst|pm|pls|please))?\s*[?.!,]*$",
    re.IGNORECASE)

_PARTY_TOWN_RE = re.compile(
    rf"\b(?:wanna\s+|want\s+to\s+|anyone\s+for\s+)?(?:party|pt)\s+(?:at\s+|in\s+|to\s+|for\s+)?{_TOWN_TARGET}\b",
    re.IGNORECASE)


def _content_words(text):
    """The substantive lowercase words in a line - letters only, stopwords and 1-char tokens removed."""
    return [w for w in _WORD_RE.findall((text or "").lower()) if (len(w) > 2) and (w not in _STOPWORDS)]


def _topic_words(text):
    """Content words specific enough to represent a conversation subject (drops channel boilerplate like WTS/adena)."""
    return [w for w in _WORD_RE.findall((text or "").lower()) if (len(w) > 2) and (w not in _TOPIC_STOPWORDS)]


def _log_body(entry):
    """A shared-channel log entry is either 'Name: message' or a bare seed line; return just the message part."""
    return entry.split(":", 1)[1] if ":" in entry else entry


def dominant_topic(log, window=6, min_hits=3):
    """The content word that has dominated the last `window` lines, or '' if none has. A topic becomes exhausted
    once the same substantive word appears in at least `min_hits` distinct recent lines."""
    lines = _snapshot(log)[-window:]
    if len(lines) < min_hits:
        return ""
    counts = {}
    for entry in lines:
        for word in set(_topic_words(_log_body(entry))):
            counts[word] = counts.get(word, 0) + 1
    if not counts:
        return ""
    word, hits = max(counts.items(), key=lambda kv: kv[1])
    return word if hits >= min_hits else ""


def _active_topic_cooldowns(channel, now=None):
    """Current exhausted topic words for SHOUT/TRADE, pruning expired entries opportunistically."""
    channel = (channel or "").upper()
    if channel not in _topic_cooldowns:
        return frozenset()
    now = time.time() if now is None else now
    with _topic_lock:
        bucket = _topic_cooldowns[channel]
        expired = [topic for topic, until in bucket.items() if until <= now]
        for topic in expired:
            bucket.pop(topic, None)
        return frozenset(bucket)


def _cooldown_topic(channel, topic, now=None):
    """Mark one dominant topic exhausted so fresh ambient ticks cannot immediately revive it."""
    channel = (channel or "").upper()
    topic = (topic or "").strip().lower()
    if channel not in _topic_cooldowns or not topic:
        return
    now = time.time() if now is None else now
    with _topic_lock:
        _topic_cooldowns[channel][topic] = max(
            _topic_cooldowns[channel].get(topic, 0), now + _TOPIC_COOLDOWN_SECONDS)


def refresh_topic_lifecycle(channel, log):
    """Detect a newly exhausted topic, put it on cooldown, and return the current blocked topic set. When a topic
    is exhausted for the first time, purge its old lines from the rolling context as well: otherwise an unchanged
    six-line log could rediscover and extend the same dead topic on every ambient timer even though nobody said it
    again."""
    active = _active_topic_cooldowns(channel)
    stale = dominant_topic(log)
    if stale and stale not in active:
        _cooldown_topic(channel, stale)
        # Purge under the log lock so the clear+extend is atomic: a concurrent append blocks until the rewrite
        # finishes and then lands on the purged deque instead of being silently dropped.
        with _log_lock:
            kept = [entry for entry in log if stale not in set(_topic_words(_log_body(entry)))]
            log.clear()
            log.extend(kept)
    return stale, _active_topic_cooldowns(channel)


def _line_mentions_topics(line, topics):
    return bool(set(_topic_words(line)) & set(topics or ()))


def public_context(log, blocked_topics, limit=8, quiet="(channel is quiet)"):
    """Recent channel context with exhausted-topic lines removed. Telling a weak model 'don't say windwalks' while
    feeding it six windwalks lines still anchors it on the word; deleting those lines makes rotation deterministic."""
    blocked = set(blocked_topics or ())
    kept = []
    for entry in _snapshot(log):
        if blocked and _line_mentions_topics(_log_body(entry), blocked):
            continue
        kept.append(entry)
    return "\n".join(kept[-limit:]) if kept else quiet


def is_echo(line, log, window=4, overlap=0.6):
    """True when `line` mostly parrots recent channel content instead of adding anything."""
    words = _topic_words(line)
    if not words:
        return True
    recent = set()
    for entry in _snapshot(log)[-window:]:
        recent.update(_topic_words(_log_body(entry)))
    if not recent:
        return False
    unique = set(words)
    shared = sum(1 for w in unique if w in recent)
    return (shared / len(unique)) >= overlap


def is_low_value_public_line(line):
    """Deterministic backstop for agreement/laughter-only bot chatter. Two substantive words is normally enough;
    one substantive word is allowed only when it is a real question or a recognizable market/party call."""
    words = set(_content_words(line))
    if len(words) >= 2:
        return False
    if len(words) == 1:
        low = (line or "").lower()
        if "?" in line or re.search(r"\b(?:wts|wtb|wtt|pc|lfm|lfp|lfg)\b", low):
            return False
    return True


def invalid_town_party_call(line):
    """Catch direct autonomous LFM/party calls that use a town itself as the target (e.g. 'lfm 2 dd giran')."""
    return bool(_LFM_TOWN_AT_END_RE.search(line or "") or _PARTY_TOWN_RE.search(line or ""))


def public_line_problem(channel, line, log, human=False):
    """Return a stable diagnostic reason when a generated public line should be suppressed. Human-directed replies
    are intentionally exempt from echo/topic/short-line filtering: a player may revive a subject and deserves a
    natural short answer. Safety/output validation still applies to every mode independently."""
    if not line:
        return ""
    if human:
        return ""
    channel = (channel or "").upper()
    if channel == "SHOUT" and invalid_town_party_call(line):
        return "party-target-is-town"
    blocked = _active_topic_cooldowns(channel)
    if blocked and _line_mentions_topics(line, blocked):
        return "topic-cooldown"
    if is_low_value_public_line(line):
        return "low-content"
    if is_echo(line, log, overlap=0.75):
        return "echo"
    return ""


def ambient_shout_grounding(bot_level, blocked_topics):
    """Ground spontaneous shout in real data. Prefer one real hunting spot that actually fits this bot's level, so
    an LFM seed is not only a real zone but a plausible one for the speaker. Fall back to the existing random facts
    when level is unavailable. Exhausted topics are excluded from both paths."""
    blocked = set(blocked_topics or ())
    spot = ""
    if bot_level:
        for _ in range(8):
            candidate = knowledge.farm_spot_for_level(bot_level)
            if not candidate:
                break
            if not _line_mentions_topics(candidate, blocked):
                spot = candidate
                break
    if spot:
        extra = knowledge.random_knowledge_note(1, allow={"party", "general"}, deny={"town"}, avoid=blocked)
        return ("\n\nA real level-appropriate hunting detail you may use if you choose to make an LFM/party line:\n- "
                + spot + extra)
    return knowledge.random_knowledge_note(2, allow={"location", "party", "general"}, deny={"town"}, avoid=blocked)

# ===== FPC-050: mode-specific output contract enforcement =====
# Each mode's prompt asks for a specific SHAPE - one short line, only certain action tags, or a fixed structured
# token set. A prompt is a behavior spec, not a guarantee, so validate_output() enforces that shape on the model's
# reply before it leaves the brain. This is the contract pass; sanitize() remains the separate safety pass (leaks,
# disclosure, contact info). Applied at the single /chat return point, so it covers every mode uniformly.

# Action tags that are legitimate for each mode. Every other mode may emit NO tags; a tag outside its mode's set
# (a hallucinated [[DISBAND]] in a whisper, a [[SHOP]] in say chat) is stripped here. Java still authorizes the
# surviving destructive tags against the player's actual message (FPC-044 / FPC-046); this only bounds the surface.
_ALLOWED_TAGS = {
    "WHISPER": frozenset({"MEET", "SHOP", "PARTY"}),
    "PARTY": frozenset({"ASSIST", "FREE", "FOLLOW", "STAY", "TP", "GRACE", "DISBAND"}),
    "BUDDY": frozenset({"FOLLOW", "STAY", "TP", "GRACE", "BUFF", "DISBAND"}),
}

# Java's party/buddy tag parsers accept aliases (GATHER->FOLLOW, HOLD->STAY) and MALFORMED endings that weak models
# emit - a single ']' or ')', '))', '])' instead of ']]', e.g. "[[GATHER])". The Python contract must recognize
# exactly what Java will act on, or such a tag slips past validate_output unstripped and Java still executes it (so
# Python would not be the sole protocol gate) while the raw junk also reaches the player. This tolerant regex matches
# Java's grammar, the alias map folds GATHER/HOLD onto their canonical action, and _validate_chat re-emits only the
# mode's allowed tags in canonical [[TAG]] / [[TAG:args]] form - nothing malformed or foreign survives (FPC-020
# review, finding 4). Args exclude ']' and ')' so an ending is never swallowed.
_CONTROL_TAG_RE = re.compile(r"\[\[\s*([A-Za-z]+)\s*(?::\s*([^\]\)]*?)\s*)?[\]\)]{1,2}")

_TAG_ALIASES = {"GATHER": "FOLLOW", "HOLD": "STAY"}

# FPC-062: MEET is strictly typed against the finite server vocabulary so Python and Java share identical grammar.
# Java's MEET parser only accepts a single alphabetic token, so an arg like "gate keeper" (with a space) would slip
# past a name-only check here and then fail to match/strip in Java, leaking the control text into chat. Python now
# folds every arg to one of these canonical spots (a superset of Java's normalizeMeetSpot tokens plus the common
# multi-word forms) and drops a MEET whose destination it cannot classify.
_MEET_SPOTS = {
    "gk": "gatekeeper", "gate": "gatekeeper", "gatekeeper": "gatekeeper", "gate keeper": "gatekeeper", "teleporter": "gatekeeper",
    "wh": "warehouse", "warehouse": "warehouse", "ware": "warehouse", "ware house": "warehouse",
    "shop": "shop", "store": "shop", "merchant": "shop", "grocery": "shop", "grocer": "shop",
    "cancel": "cancel", "no": "cancel", "nvm": "cancel", "nevermind": "cancel", "never mind": "cancel", "abort": "cancel",
}

def _normalize_meet_spot(arg):
    """Fold a MEET argument to one of gatekeeper/warehouse/shop/cancel, or None when it is not a known spot."""
    key = re.sub(r"[^a-z ]+", "", (arg or "").lower())
    key = re.sub(r"\s+", " ", key).strip()
    return _MEET_SPOTS.get(key) or _MEET_SPOTS.get(key.replace(" ", ""))

# The fixed vocabulary the LFP role classifier may output; anything else in its reply is dropped.
_LFP_ROLES = ("tank", "warrior", "dd", "archer", "dagger", "nuker", "healer", "buffer")

# Backstop length cap for a single chat line's prose (tags excluded). Normal replies are far shorter; this only
# trims runaway output, at a word boundary and with no ellipsis (a game chat line does not show one naturally).
_MAX_CHAT_PROSE = 300

_TRADE_ACTION_TAGS = frozenset({"MEET", "SHOP"})

# Whisper tags Java authorizes after the model proposes them, so they never go into the kept conversation history.
_HISTORY_DROP_TAGS = _TRADE_ACTION_TAGS | {"PARTY"}


def history_text(reply):
    """The reply as kept in (player, bot) whisper history: the MEET/SHOP/PARTY action tags removed. Java decides whether a
    proposed meet or store actually happens (it refuses one with no deal or no player agreement), so a stored tag could
    record an action that never ran, and the model later claimed "you agreed, are you coming?" about a meet that never
    started (FPC-069). What really happened reaches the brain from Java instead (X-Meet-State, the deal headers)."""
    def _drop(match):
        name = _TAG_ALIASES.get(match.group(1).upper(), match.group(1).upper())
        return " " if name in _HISTORY_DROP_TAGS else match.group(0)
    return re.sub(r"\s+", " ", _CONTROL_TAG_RE.sub(_drop, reply or "")).strip()


def strip_party_tag(reply):
    """The reply without any PARTY tag (malformed endings included)."""
    def _drop(match):
        name = _TAG_ALIASES.get(match.group(1).upper(), match.group(1).upper())
        return " " if name == "PARTY" else match.group(0)
    return re.sub(r"\s+", " ", _CONTROL_TAG_RE.sub(_drop, reply or "")).strip()


NO_DEAL_NOTE = ("\n\nTrade state (set by the server): you have NO trade set up with this player right now. If they "
                "want to buy or sell something with you, say you don't have it or aren't trading right now, and tell "
                "them to post a WTB or WTS in trade chat. Do not quote a price, haggle, agree a deal, or agree to meet "
                "for a trade, and never add a MEET or SHOP tag.")


def _first_nonempty_line(text):
    """The first line with visible content, stripped; '' when there is none."""
    for line in (text or "").splitlines():
        stripped = line.strip()
        if stripped:
            return stripped
    return ""

def _cap_prose(text, limit):
    """Trim text to at most limit characters at a word boundary, without an ellipsis."""
    if len(text) <= limit:
        return text
    cut = text[:limit].rstrip()
    space = cut.rfind(" ")
    return (cut[:space] if space > 0 else cut).rstrip()

def _validate_chat(mode, text):
    """A chat reply must be a SINGLE line (no newline can reach a game-chat packet), carry only the action tags
    its mode allows, and stay under the backstop length cap. Every control-looking [[...]] sequence (including the
    malformed endings and GATHER/HOLD aliases Java tolerates) is consumed; an allowed tag is re-emitted in canonical
    [[TAG]] / [[TAG:args]] form, and anything else is dropped, so Java and the player only ever see canonical
    allowed tags."""
    allowed = _ALLOWED_TAGS.get(mode, frozenset())
    kept = []

    def _sift(match):
        name = _TAG_ALIASES.get(match.group(1).upper(), match.group(1).upper())
        if name not in allowed:
            return " "
        args = (match.group(2) or "").strip()
        # FPC-062: type the arguments, not just the tag name, so Python emits only what Java's parsers accept.
        if name == "MEET":
            spot = _normalize_meet_spot(args)
            if spot is not None:  # drop an unclassifiable destination rather than leak it into chat
                kept.append(f"[[MEET:{spot}]]")
        elif name == "SHOP":
            kept.append("[[SHOP]]")  # Java owns side/item/price/count; the tag is only a transition signal
        else:
            kept.append(f"[[{name}:{args}]]" if args else f"[[{name}]]")
        return " "

    prose = _CONTROL_TAG_RE.sub(_sift, text or "")
    prose = re.sub(r"\s+", " ", prose).strip()
    prose = _cap_prose(prose, _MAX_CHAT_PROSE)
    return " ".join(part for part in ([prose] + kept) if part).strip()

def _validate_item(text):
    """The ITEM classifier must return a plain item name on one line, no tags or emphasis. Java treats '' / 'NONE'
    (case-insensitive) as 'no item', so an empty result normalizes to NONE."""
    name = _CONTROL_TAG_RE.sub(" ", _first_nonempty_line(text))
    name = name.replace("*", " ").replace("`", " ").strip().strip('"').strip("'").strip()
    name = re.sub(r"\s+", " ", name)
    name = _cap_prose(name, 60)
    return name or "NONE"

def _validate_lfp(text):
    """The LFP classifier must return only role tokens from a fixed vocabulary (repeated per wanted slot), or NONE.
    Keep only valid tokens in order; drop any prose the model added around them."""
    roles = [token for token in re.split(r"[^a-z]+", (text or "").lower()) if token in _LFP_ROLES]
    return ", ".join(roles) if roles else "NONE"

def validate_output(mode, text):
    """Enforce the mode's output contract on the model reply (FPC-050). Structured modes get their own shape; every
    other mode is treated as a single-line chat reply with a mode-specific allowed-tag set."""
    if mode == "ITEM":
        return _validate_item(text)
    if mode == "LFP":
        return _validate_lfp(text)
    return _validate_chat(mode, text)

def finalize_reply(mode, raw):
    """Produce the final, player-visible reply from a raw model output: the safety pass (sanitize) followed by the
    mode output contract (validate_output). Private conversation modes finalize the reply through here BEFORE storing
    it in the (player, bot) history, so the turn kept as context is byte-for-byte what Java and the player received.
    Previously history kept the pre-contract text, so a later turn could be fed a reply the player never saw (a
    stripped action tag, an uncollapsed multi-line reply). validate_output is idempotent, so the /chat return point
    can re-apply the contract for the modes that do not route through here without changing an already-finalized
    reply."""
    safe = sanitize(raw)
    # Record the post-safety, pre-contract text so diagnostics can still detect a validator trim on private modes,
    # where the contract is applied HERE rather than at the /chat return point (FPC-051 stage tracking).
    diagnostics._diag.pre_contract = safe
    return validate_output(mode, safe)
