"""Provider choice, model and the request time budget, read from the environment when the brain starts."""
import os
from dotenv import load_dotenv

load_dotenv()

# Supported LLM providers. Every one of these speaks the OpenAI chat-completions
# protocol, so a single OpenAI() client handles them all - only the base URL,
# the default model, and the API-key env var differ. Ollama and KoboldCPP are the
# local/offline options and need no real key; the rest are cloud APIs keyed by
# <NAME>_API_KEY. setup_brain.bat writes PROVIDER, MODEL and the relevant key into .env.
#
# KoboldCPP (FPC-522) answers with whatever model it was started with, so its MODEL is only a label. Its address
# can be moved with KOBOLDCPP_URL (KoboldCPP's --port flag, or another PC), and KOBOLDCPP_API_KEY is only needed
# when KoboldCPP was started with --password.
PROVIDERS = {
    "ollama":     {"base_url": "http://localhost:11434/v1",     "default_model": "gemma3:12b",     "key_env": None},
    "koboldcpp":  {"base_url": "http://localhost:5001/v1",      "default_model": "koboldcpp",      "key_env": None,
                   "url_env": "KOBOLDCPP_URL", "optional_key_env": "KOBOLDCPP_API_KEY"},
    "deepseek":   {"base_url": "https://api.deepseek.com",      "default_model": "deepseek-chat",  "key_env": "DEEPSEEK_API_KEY"},
    "openai":     {"base_url": "https://api.openai.com/v1",     "default_model": "gpt-4o-mini",    "key_env": "OPENAI_API_KEY"},
    "groq":       {"base_url": "https://api.groq.com/openai/v1", "default_model": "llama-3.3-70b-versatile", "key_env": "GROQ_API_KEY"},
    "openrouter": {"base_url": "https://openrouter.ai/api/v1",  "default_model": "deepseek/deepseek-chat", "key_env": "OPENROUTER_API_KEY"},
    "mistral":    {"base_url": "https://api.mistral.ai/v1",     "default_model": "mistral-small-latest", "key_env": "MISTRAL_API_KEY"},
}

PROVIDER = os.getenv("PROVIDER", "deepseek").strip().lower()

if PROVIDER not in PROVIDERS:
    raise ValueError("PROVIDER must be one of: " + ", ".join(PROVIDERS))

_cfg = PROVIDERS[PROVIDER]

# Model: an explicit MODEL wins; then the legacy OLLAMA_MODEL (older .env files
# only wrote that); then the provider's default.
MODEL = os.getenv("MODEL", "").strip()

if not MODEL and PROVIDER == "ollama":
    MODEL = os.getenv("OLLAMA_MODEL", "").strip()

if not MODEL:
    MODEL = _cfg["default_model"]

# Base URL: the provider's default, unless the provider allows an override (KOBOLDCPP_URL). A bare host:port such as
# http://192.168.1.20:5001 gets the /v1 the OpenAI client needs.
BASE_URL = _cfg["base_url"]

if _cfg.get("url_env"):
    _url = os.getenv(_cfg["url_env"], "").strip().rstrip("/")
    if _url:
        BASE_URL = _url if _url.endswith("/v1") else _url + "/v1"

# Key: the local providers accept any non-empty string (KoboldCPP takes a real one only when started with
# --password); the cloud providers need a real key.
if _cfg["key_env"] is None:
    _api_key = "ollama"
    if _cfg.get("optional_key_env"):
        _api_key = os.getenv(_cfg["optional_key_env"], "").strip() or "koboldcpp"
else:
    _api_key = os.getenv(_cfg["key_env"], "").strip()
    if not _api_key:
        raise ValueError(f"{PROVIDER} needs {_cfg['key_env']} set (run setup_brain.bat to configure it).")

# Provider request budget. The Java bridge (FakePlayerChatManager) waits BRAIN_TIMEOUT_SECONDS (45s) for our reply,
# so the provider call MUST end before that. If it does not, Java gives up while this thread keeps running, and -
# because a private turn holds the per-(player, bot) lock for the whole request (FPC-048) - a single hung model call
# would keep that lock and stall every later message in that conversation behind it. So the provider attempt is
# capped well under Java's timeout, and retries are bounded so timeout * (retries + 1) stays under the bridge
# timeout. Both are env-overridable; a slow local Ollama model still fits comfortably inside the default 40s.
LLM_TIMEOUT_SECONDS = float(os.getenv("BRAIN_LLM_TIMEOUT", "40"))

LLM_MAX_RETRIES = int(os.getenv("BRAIN_LLM_RETRIES", "0"))

# FPC-065: enforce the timeout budget as a startup invariant, not just a comment. If a misconfiguration lets the
# worst-case provider wall time reach Java's bridge timeout, Java can give up while Python is still running, and with
# per-conversation serialization (FPC-048/FPC-059/FPC-064) a later turn would wait behind the abandoned one - the exact
# ordering break those fixes prevent. So refuse to start out of budget instead of failing subtly in production.
#
# FPC-075: this value is a FIXED constant, not an env override. It must equal Java's hardcoded BRAIN_TIMEOUT_SECONDS
# (45s in FakePlayerChatManager, PhantomPartyManager and PhantomBuddyManager). The real Java HTTP client does not read
# any env here, so an override could certify a provider budget Java would still cut off at 45s - blessing a config Java
# will not honor. There is one source of truth: raising the real ceiling means changing Java's constant AND this number
# together, not an environment variable.
JAVA_BRIDGE_TIMEOUT_SECONDS = 45.0  # single source of truth: must equal Java's BRAIN_TIMEOUT_SECONDS

_TIMEOUT_SAFETY_MARGIN_SECONDS = 3.0

_WORST_CASE_PROVIDER_SECONDS = LLM_TIMEOUT_SECONDS * (LLM_MAX_RETRIES + 1)

if (_WORST_CASE_PROVIDER_SECONDS + _TIMEOUT_SAFETY_MARGIN_SECONDS) > JAVA_BRIDGE_TIMEOUT_SECONDS:
    raise ValueError(
        f"Provider timeout budget too large: BRAIN_LLM_TIMEOUT={LLM_TIMEOUT_SECONDS}s x (BRAIN_LLM_RETRIES="
        f"{LLM_MAX_RETRIES}+1) = {_WORST_CASE_PROVIDER_SECONDS}s, plus a {_TIMEOUT_SAFETY_MARGIN_SECONDS}s margin, must "
        f"stay under the Java bridge timeout ({JAVA_BRIDGE_TIMEOUT_SECONDS}s, fixed to match Java's hardcoded "
        f"BRAIN_TIMEOUT_SECONDS). Lower BRAIN_LLM_TIMEOUT or BRAIN_LLM_RETRIES (game chat should keep retries at 0)."
    )
