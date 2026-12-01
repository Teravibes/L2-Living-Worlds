"""Entry point of the chat brain. The code lives in the brain_service package next to this file.

Start it with `python fpc_brain.py` (setup_brain.bat and setup_brain.sh do). Importing this module loads the
knowledge base and the saved player memory, as it always did.
"""
import sys
import types

from brain_service import config, diagnostics, providers, memory, knowledge, contracts, personas, routes

_MODULES = (config, diagnostics, providers, memory, knowledge, contracts, personas, routes)


def __getattr__(name):
    """Every name of the brain can still be read from this module (fpc_brain.sanitize, fpc_brain.app). It is looked up
    in the module that owns it each time, so the value is always the current one. To replace a value, set it on
    its own module (providers.call_llm = ...), not here."""
    for module in _MODULES:
        if name in vars(module):
            return vars(module)[name]
    raise AttributeError(f"module {__name__!r} has no attribute {name!r}")


class _BrainModule(types.ModuleType):
    """Refuses to set a name of the brain on this module. Such a value would stay here and the brain would never use
    it, because the brain reads the name from the module that owns it."""

    def __setattr__(self, name, value):
        if not name.startswith("__"):
            for module in _MODULES:
                if name in vars(module):
                    raise AttributeError(f"{name} belongs to {module.__name__}: set {module.__name__}.{name}, "
                        f"a value set on {self.__name__} is not used by the brain")
        super().__setattr__(name, value)


# Only when this module is registered under its name (it is when started or imported the normal way).
if getattr(sys.modules.get(__name__), "__dict__", None) is globals():
    sys.modules[__name__].__class__ = _BrainModule

knowledge.load_knowledge()
memory.load_memory()
print(f"Memory: {sum(len(v.get(c, [])) for v in memory._memory.values() if isinstance(v, dict) for c in ('trade', 'party', 'social'))} remembered fact(s).")

if __name__ == "__main__":
    if config.PROVIDER == "ollama" and providers.OLLAMA_KEEP_WARM:
        providers.start_ollama_keep_warm()
    if config.PROVIDER == "koboldcpp":
        print(f"Using KoboldCPP at {config.BASE_URL}, it answers with whatever model it was started with.")
    print(f"FPC brain running: {config.PROVIDER} ({config.MODEL})")
    routes.app.run(host="127.0.0.1", port=5000)
