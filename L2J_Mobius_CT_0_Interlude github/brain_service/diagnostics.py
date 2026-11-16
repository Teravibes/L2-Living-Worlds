"""Per request diagnostics: why a reply is what it is, and the console log line for each request."""
import os
import threading

from . import config

# Per-request AI diagnostics (FPC-051, observability slice). A request can end in silence for several different
# reasons (the model said nothing, a guardrail dropped the line, the validator emptied it, the provider errored),
# and the old single print could not tell them apart. call_llm() records each raw model output here on the request
# thread so /chat can report why a reply is what it is. Thread-local, so concurrent requests never mix records.
_diag = threading.local()

def _diag_reset():
    """Start a fresh diagnostic record for the current request thread."""
    _diag.raw = []
    _diag.pre_contract = None   # the reply AFTER the safety pass but BEFORE the output contract (set by finalize_reply)
    _diag.provider_error = None  # the exception type if a provider call threw, so a failure is not misread as silence
    _diag.quality_drop = None    # deterministic public-chat quality gate (echo, filler, stale topic, bad party target)
    _diag.own_name = None        # the answering bot's name, so a reply that starts with "<own name>:" is cleaned

def _diag_record_raw(text):
    """Record one raw model output for the current request (called from call_llm)."""
    bucket = getattr(_diag, "raw", None)
    if bucket is not None:
        bucket.append(text or "")

def _diag_record_provider_error(exc):
    """Record that a provider call failed (timeout, connection, HTTP, auth), so diagnostics report provider-error
    instead of model-empty (a failed call records no raw output, which used to look identical to silence)."""
    _diag.provider_error = type(exc).__name__

def _diag_record_quality_drop(reason):
    """Record why deterministic public-chat quality control intentionally suppressed a model line/request."""
    if reason:
        _diag.quality_drop = reason

# Chat content (the player's message and the bot's reply, for EVERY mode - ambient, shout, trade, party, whisper,
# etc.) is logged alongside the structural fields (mode, provider, latency, lengths, outcome). This is an offline,
# solo "Living World", so seeing what the bots actually say in the console is useful and the chat is the operator's
# own, hence content logging is ON by default.
#
# Three env names all control it, equivalent: BRAIN_LOG_CONTENT / BRAIN_LOG_ALL are the clear names (this logs ALL
# channels, not only private whispers); BRAIN_LOG_PRIVATE is the original, kept working so existing .env files do not
# break. To turn content OFF (e.g. a shared or public host where whispers should not hit the log), set any of them to
# "false". With none set, it stays on. If several are set, an explicit "true" wins.
_content_flags = [os.getenv(_name) for _name in ("BRAIN_LOG_CONTENT", "BRAIN_LOG_ALL", "BRAIN_LOG_PRIVATE")]

_content_set = [v.strip().lower() for v in _content_flags if v is not None]

LOG_CONTENT = any(v == "true" for v in _content_set) if _content_set else True

def diagnostic_outcome(provider_error, raw_joined, pre_validate, final_reply, quality_drop=None):
    """Classify why the final reply is what it is, so a silent or altered reply is not opaque.
    - provider-error: the provider call itself failed (timeout, connection, HTTP, auth) - NOT model silence.
    - quality-dropped: deterministic public-chat quality control suppressed filler/echo/stale-topic nonsense.
    - model-empty: the model returned nothing (or opted out / said 'pass').
    - guardrail-dropped: the model spoke, but the safety pass (sanitize/clean_reply) removed all of it.
    - validator-dropped: it survived the safety pass but the output contract emptied it.
    - validator-trimmed: the output contract changed it (stripped a foreign tag, forced one line, capped length).
    - ok: returned as produced.
    `pre_validate` is the reply after the safety pass but before the output contract - taken from the finalize_reply
    stage for private modes and from the /chat reply for the others - so the trim is detected on both paths."""
    if provider_error:
        return "provider-error"
    if quality_drop:
        return "quality-dropped"
    if not (raw_joined or "").strip():
        return "model-empty"
    if not (pre_validate or "").strip():
        return "guardrail-dropped"
    if not (final_reply or "").strip():
        return "validator-dropped"
    if final_reply != pre_validate:
        return "validator-trimmed"
    return "ok"

def log_diagnostics(request_id, mode, fpc, player, latency_ms, message, pre_validate, final_reply):
    """Emit one structured diagnostic line per /chat request. Content fields are included only when LOG_CONTENT."""
    raw = getattr(_diag, "raw", None) or []
    raw_joined = " | ".join(raw)
    provider_error = getattr(_diag, "provider_error", None)
    quality_drop = getattr(_diag, "quality_drop", None)
    fields = [
        f"id={request_id}",
        f"mode={mode}",
        f"provider={config.PROVIDER}",
        f"model={config.MODEL}",
        f"fpc={fpc}",
        f"latency_ms={latency_ms}",
        f"llm_calls={len(raw)}",
        f"in_len={len(message or '')}",
        f"raw_len={len(raw_joined)}",
        f"final_len={len(final_reply or '')}",
        f"outcome={diagnostic_outcome(provider_error, raw_joined, pre_validate, final_reply, quality_drop)}",
    ]
    if provider_error:
        fields.append(f"provider_error={provider_error}")
    if quality_drop:
        fields.append(f"quality_drop={quality_drop}")
    if LOG_CONTENT:
        fields.append(f"player={player!r}")
        fields.append(f"in={(message or '')!r}")
        fields.append(f"raw={raw_joined!r}")
        fields.append(f"final={(final_reply or '')!r}")
    print("[brain] " + " ".join(fields))
