"""The chat brain, by area. fpc_brain.py is the entry point that starts it.

config        provider, model and the request time budget
diagnostics   per request diagnostics and the console log line
providers     the model client, call_llm and the Ollama keep warm loop
memory        conversations, shared chat logs, turn locks and saved player facts
knowledge     the Lineage 2 fact files and their retrieval
contracts     guardrail filters, public chat quality gates and output rules
personas      voices, personas and the notes built from the game headers
routes        the Flask app and the /chat route

A module reaches another one through its name (providers.call_llm, memory._memory), never through a copied
name, so a value replaced in its own module is seen everywhere.
"""
