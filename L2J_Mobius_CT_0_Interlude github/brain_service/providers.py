"""The model client, the one call every chat mode makes, and keeping a local Ollama model loaded."""
import os
import json
import time
import threading
import urllib.error
import urllib.parse
import urllib.request
from openai import OpenAI

from . import config
from . import diagnostics

client = OpenAI(api_key=config._api_key, base_url=config._cfg["base_url"], timeout=config.LLM_TIMEOUT_SECONDS, max_retries=config.LLM_MAX_RETRIES)

def call_llm(system, messages, max_tokens=70, temperature=1.0):
    # timeout is passed explicitly (as well as configured on the client) so the provider attempt is guaranteed to
    # end before Java's 45s bridge timeout, and cannot hold a private turn lock open indefinitely (see the client
    # setup note above).
    try:
        resp = client.chat.completions.create(model=config.MODEL, max_tokens=max_tokens, temperature=temperature,
            messages=[{"role": "system", "content": system}] + messages, timeout=config.LLM_TIMEOUT_SECONDS)
    except Exception as exc:
        # Record the failure so diagnostics report provider-error rather than misreading it as an empty model reply,
        # then re-raise for the existing /chat handler (which falls back to canned chat / silence).
        diagnostics._diag_record_provider_error(exc)
        raise
    content = (resp.choices[0].message.content or "").strip()
    diagnostics._diag_record_raw(content)
    return content

# Keep the local Ollama model loaded. A cold load can take longer than LLM_TIMEOUT_SECONDS when the models are on a
# hard drive, and a timed out chat call cancels the load, so the model would never finish loading. So load it before
# accepting chat, without the chat timeout, then refresh it regularly because Ollama unloads an idle model and each
# chat call resets the idle timer to Ollama's default. It unloads OLLAMA_KEEP_WARM_IDLE after the brain stops.
# Set BRAIN_OLLAMA_KEEP_WARM=0 in .env to turn this off and free the GPU memory between chats.
OLLAMA_KEEP_WARM = os.getenv("BRAIN_OLLAMA_KEEP_WARM", "1").strip() != "0"

OLLAMA_LOAD_TIMEOUT_SECONDS = 300

OLLAMA_REFRESH_SECONDS = 120

OLLAMA_STARTUP_WAIT_SECONDS = 180

OLLAMA_KEEP_WARM_IDLE = "5m"

def _ollama_refresh_model():
    """Load the model if needed and restart its idle timer. A request with no prompt generates nothing."""
    body = json.dumps({"model": config.MODEL, "keep_alive": OLLAMA_KEEP_WARM_IDLE}).encode("utf-8")
    url = config._cfg["base_url"].removesuffix("/v1") + "/api/generate"
    req = urllib.request.Request(url, data=body, headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=OLLAMA_LOAD_TIMEOUT_SECONDS) as resp:
        resp.read()

def _ollama_keep_warm_loop():
    while True:
        time.sleep(OLLAMA_REFRESH_SECONDS)
        try:
            _ollama_refresh_model()
        except Exception as exc:
            print(f"Could not refresh {config.MODEL} in Ollama: {exc}")

def start_ollama_keep_warm():
    """Load the model before the server starts, then keep it loaded. A failure here never stops the brain."""
    print(f"Loading {config.MODEL} into Ollama, this can take a minute or two on a hard drive...")
    started = time.time()
    while True:
        try:
            _ollama_refresh_model()
            print(f"{config.MODEL} loaded in {time.time() - started:.0f}s")
            break
        except urllib.error.URLError as exc:
            # After a reboot the brain can start before Ollama does, so give Ollama time to come up.
            refused = isinstance(exc.reason, ConnectionRefusedError)
            if refused and time.time() - started < OLLAMA_STARTUP_WAIT_SECONDS:
                print("Waiting for Ollama to start...")
                time.sleep(5)
                continue
            print(f"Could not load {config.MODEL} before starting, chat may time out until it loads: {exc}")
            break
        except Exception as exc:
            print(f"Could not load {config.MODEL} before starting, chat may time out until it loads: {exc}")
            break
    threading.Thread(target=_ollama_keep_warm_loop, daemon=True).start()
