"""The Flask app and the /chat route."""
import time
import uuid
from flask import Flask, request, Response

from . import diagnostics
from . import providers
from . import memory
from . import knowledge
from . import contracts
from . import personas

app = Flask(__name__)

@app.route("/chat", methods=["POST"])
def chat():
    request_id = uuid.uuid4().hex[:8]
    started = time.time()
    diagnostics._diag_reset()
    fpc = request.headers.get("X-FPC", "a player")
    diagnostics._diag.own_name = request.headers.get("X-FPC", "").strip() or None
    mode = request.headers.get("X-Mode", "WHISPER").upper()
    location = request.headers.get("X-Location", "").strip()
    # A real player (not a bot) is addressing a public channel; when set, the bot must answer instead of
    # being allowed to stay silent with "pass" - so players don't get ignored on shout.
    human = request.headers.get("X-Human", "false").strip().lower() == "true"
    # Where the bot actually is, so it can answer "where are you?" truthfully instead of inventing a spot.
    loc_note = (f" You are currently {location} in the game world. This is where you actually are right now: "
                "do NOT claim to be in a different town or zone, traveling, or off farming/hunting somewhere else, "
                "and if asked where you are or where to meet, answer truthfully with that.") if location else ""
    loc_note += personas.meet_note_from_headers()
    loc_note += personas.activity_note(request.headers.get("X-Activity", ""))
    message = request.get_data(as_text=True)
    voice, temperature = personas._voice(fpc)  # this bot's stable personality + creativity
    deal_note = personas.deal_note_from_headers()
    reply = ""
    # FPC-048: serialize the whole turn for a private (player, bot) conversation so concurrent messages to the same
    # bot cannot interleave their history writes or be returned out of order. Stateless and shared-channel modes
    # take no lock.
    turn_lock = memory.turn_lock_for(request.headers.get("X-Player", "someone"), fpc) if mode in memory._PRIVATE_TURN_MODES else None
    if turn_lock is not None:
        turn_lock.acquire()
    try:
        if mode == "ITEM":
            # Translate trade-chat shorthand/slang into a plain item name for a datapack search.
            system = ("You convert Lineage 2 Interlude trade-chat shorthand into the plain English item name. "
                      "Reply with ONLY the item name, nothing else, no quotes, no extra words. "
                      "Expand grade letters (d/c/b/a/s) as '<name> <grade>-grade'. Ignore quantities, prices and filler. "
                      "Examples: 'ssd' -> Soulshot D-grade; 'ss c' -> Soulshot C-grade; 'bsps' -> Blessed Spiritshot; 'bssd' -> Blessed Spiritshot D-grade; 'bssb' -> Blessed Spiritshot B-grade; "
                      "'spsd' -> Spiritshot D-grade; 'soe' -> Scroll of Escape; 'ewd' -> Enchant Weapon D-grade; "
                      "'gemstone d' -> Gemstone D; 'iron ore' -> Iron Ore. If there is no clear item, reply: NONE")
            reply = providers.call_llm(system + knowledge.knowledge_note(message, k=3, allow={"item"}),
                [{"role": "user", "content": message}], 20, 0.0)
        elif mode == "LFP":
            # Classify a free-form shout into the party roles the player is looking for. Java already caught the
            # explicit "lfm 2 dd healer" case with keywords; this handles natural calls ("need a box and someone
            # to tank for cruma"). Output ONLY role tokens it can use, repeated per count, comma-separated.
            system = ("You read a Lineage 2 shout and decide which PARTY ROLES the player is looking for. "
                      "Reply with ONLY a comma-separated list using EXACTLY these tokens: "
                      "tank, warrior, dd, archer, dagger, nuker, healer, buffer. Repeat a token for each one wanted "
                      "(e.g. two damage dealers -> 'dd, dd'). Use 'dd' for an unspecified damage dealer, 'warrior' "
                      "only when they specifically want a melee fighter. Map synonyms: box/support->buffer or healer "
                      "as fits; ee/bishop/cleric->healer; pp/prophet/wc/bd/sws->buffer; sorc/mage->nuker; "
                      "knight/pally->tank; rogue/th->dagger; hawkeye/bow->archer; glad/wl->warrior. "
                      "If the line is NOT looking for party members, reply with exactly: NONE")
            reply = providers.call_llm(system, [{"role": "user", "content": message}], 30, 0.0)
        elif mode == "OFFER":
            # The bot is proactively PMing the player about their trade post to set up a real deal.
            player = request.headers.get("X-Player", "someone")
            deal = request.headers.get("X-Deal", "").strip()
            hist = memory.conversation_for(player, fpc)
            memory.remember_trade_ad(player, message)
            system = personas.whisper_persona(fpc, voice) + loc_note + personas.identity_note() + memory.memory_note(player, ("trade", "social"), k=8) + deal_note
            prompt = (f'{player} just posted in trade chat: "{message}". '
                      f"You want to {deal}. Send them ONE short, casual whisper that opens the deal: state your "
                      "price and ask if they want to trade. They already named the item in their post, so do NOT "
                      "repeat the item name - just refer to it naturally (like 'it') if you need to. Do NOT ask "
                      "where to meet yet: the meeting spot comes later, only after you agree on a price. Use the "
                      "structured trade context for the price; if it says the amount is not agreed yet, ask how "
                      "many they want. Say prices in short form (k for thousands, kk for millions), never the full "
                      "number; an amount under 1000 is just the plain number. Use memory naturally if "
                      "relevant, but do not act like a stalker. Do NOT pick a meeting place and do NOT add any tag.")
            reply = contracts.finalize_reply(mode, providers.call_llm(system, [{"role": "user", "content": prompt}], 70, temperature))
            # Seed the private memory so the follow-up conversation remembers this deal.
            hist.append({"role": "assistant", "content": reply})
            memory.remember_from_exchange(player, message, reply, "OFFER")
        elif mode == "NOSELL":
            # A player posted a real item that the bots do not trade. Java owns that fact; the bot just phrases a
            # natural "it won't sell here" hint. The item name arrives in the body; X-Deal is SELL (player selling,
            # nobody buys) or BUY (player buying, nobody sells).
            player = request.headers.get("X-Player", "someone")
            side = request.headers.get("X-Deal", "").strip().upper()
            item = message.strip()
            player_action = "sell" if side == "SELL" else "buy"
            others_action = "buying" if side == "SELL" else "selling"
            system = personas.trade_persona(fpc, voice) + loc_note
            prompt = (f'{player} is trying to {player_action} "{item}" in trade chat, but you and the other traders '
                      f'around here do not deal that item at all. In ONE short, casual, in-character line, let them '
                      f'know nobody here is {others_action} that, so it will not sell. Do not offer to trade it, do '
                      "not name a price, do not suggest a different item, and do not add any tag.")
            reply = contracts.sanitize(providers.call_llm(system, [{"role": "user", "content": prompt}], 45, temperature))
        elif mode == "PARTY":
            # A player chatting/giving orders to a recruited combat party member. Reply naturally and, when it
            # fits, append an action tag the Java side parses (assist/free/follow/stay/tp/grace/disband).
            player = request.headers.get("X-Player", "someone")
            role = request.headers.get("X-Role", "party member")
            hist = memory.conversation_for(player, fpc)
            hist.append({"role": "user", "content": message})
            reply = contracts.finalize_reply(mode, providers.call_llm(personas.party_persona(fpc, role, voice) + loc_note + personas.identity_note() + memory.memory_note(player, ("party", "social"), k=8) + knowledge.knowledge_note(message),
                list(hist), 80, temperature))
            hist.append({"role": "assistant", "content": reply})
            memory.remember_from_exchange(player, message, reply, "PARTY")
        elif mode == "PARTYEVENT":
            # A lifecycle beat for a recruited combat party member (answering the LFM shout, arriving at the
            # leader, joining the party, or giving up on the invite). The body describes what just happened; the
            # bot speaks ONE natural in-character line for the moment. No action tags - this is pure chatter.
            role = request.headers.get("X-Role", "party member")
            prompt = (f"{message}\n\nSay ONE short, natural line for this moment, the way a real Interlude player "
                      "would in game chat. No action tags, no narration, no quotes.")
            reply = contracts.sanitize(providers.call_llm(personas.party_persona(fpc, role, voice) + loc_note + personas.identity_note(),
                [{"role": "user", "content": prompt}], 40, temperature))
        elif mode == "BUDDY":
            # A player giving orders/chatting to their personal support buddy. Reply naturally and, when it
            # fits, append an action tag the Java side parses (follow/stay/tp/grace/buff/disband).
            player = request.headers.get("X-Player", "someone")
            partied = request.headers.get("X-Partied", "false").strip().lower() == "true"
            buddy_level = request.headers.get("X-Buddy-Level", "").strip()
            buddy_class = request.headers.get("X-Buddy-Class", "").strip()
            buddy_state = request.headers.get("X-Buddy-State", "").strip()

            hist = memory.conversation_for(player, fpc)
            hist.append({"role": "user", "content": message})

            note = " You are currently partied with them." if partied else " You are NOT partied with them yet."
            identity = []
            if buddy_class:
                identity.append(f"class: {buddy_class}")
            if buddy_level:
                identity.append(f"level: {buddy_level}")
            if buddy_state:
                identity.append(f"state: {buddy_state}")

            if identity:
                note += "\n\nYour exact current identity/context. Treat this as factual and never contradict it:\n- " + "\n- ".join(identity)
            if buddy_class:
                # Anchor the exact class so a weak model doesn't rename it to a typical class for the role.
                note += (f"\nIf anyone asks what class you are, answer with '{buddy_class}' and never name any other "
                         "class, not even a similar or sibling class.")

            reply = contracts.finalize_reply(mode, providers.call_llm(personas.buddy_persona(fpc, voice) + loc_note + note + memory.memory_note(player, ("party", "social"), k=8) + knowledge.knowledge_note(message),
                list(hist), 80, temperature))
            hist.append({"role": "assistant", "content": reply})
            memory.remember_from_exchange(player, message, reply, "BUDDY")
        elif mode == "BUDDYCHAT":
            # The buddy spontaneously opens a bit of small talk in party chat (started server-side on a long
            # random timer), so it doesn't feel like a silent bot.
            player = request.headers.get("X-Player", "someone")
            hist = memory.conversation_for(player, fpc)
            prompt = ("Out of nowhere, start a little casual small talk with your partymate - a quick comment, "
                      "question or banter (the grind, a drop, taking a break, how they're doing, etc). Keep it "
                      "natural and ONE short line. Do not repeat your last lines. Do NOT add any tag.")
            reply = contracts.finalize_reply(mode, providers.call_llm(personas.buddy_persona(fpc, voice) + " You are currently partied with them." + memory.memory_note(player, ("party", "social"), k=8),
                list(hist) + [{"role": "user", "content": prompt}], 50, temperature))
            if reply:
                hist.append({"role": "assistant", "content": reply})
        elif mode == "WHISPER" and personas.living_memory_from_headers() is not None:
            # A living bot (FPC-413): its saved lines are the history, its mood and memory come from Java, and a line
            # against them is dropped. Short (default) keeps the prompt small for local models; Full adds the rest.
            player = request.headers.get("X-Player", "someone")
            living = personas.living_memory_from_headers()
            hist = personas.living_history(living)
            hist.append({"role": "user", "content": message})
            lvoice, ltemp = personas.living_voice(fpc, living)
            if living["full"]:
                # Full adds history and context, never other behavior: a living bot never trades (the town fakes' trade
                # rules, meet and shop tags stay out of its prompt).
                system = (personas.living_whisper_persona(fpc, lvoice) + loc_note + personas.identity_note() + personas.living_note(player, living)
                          + memory.memory_note(player, ("party", "social"), k=8) + knowledge.knowledge_note(message))
            else:
                system = personas.living_whisper_persona(fpc, lvoice) + loc_note + personas.identity_note() + personas.living_note(player, living) + knowledge.knowledge_note(message, k=2)
            reply = contracts.finalize_reply(mode, providers.call_llm(system, hist, 80, ltemp))
            if message.strip() in (personas.INVITE_OUT_OF_BLUE, personas.PARTY_OFFER_OPEN):
                reply = contracts.strip_party_tag(reply)
            reply = personas.check_living_reply(reply, living)
        elif mode == "WHISPER":
            player = request.headers.get("X-Player", "someone")
            hist = memory.conversation_for(player, fpc)
            hist.append({"role": "user", "content": message})
            recent = "\n".join(memory.trade_log) if memory.trade_log else "(nothing recent)"
            system = (personas.whisper_persona(fpc, voice) + loc_note + personas.identity_note() + memory.memory_note(player, ("trade", "party", "social"), k=8)
                      + (deal_note or contracts.NO_DEAL_NOTE) + knowledge.knowledge_note(message)
                      + f"\n\nRecent public trade chat you saw:\n{recent}")
            reply = contracts.finalize_reply(mode, providers.call_llm(system, list(hist), 80, temperature))
            if message.strip() in (personas.INVITE_OUT_OF_BLUE, personas.PARTY_OFFER_OPEN):
                reply = contracts.strip_party_tag(reply)  # an unasked-for invite is never accepted, and the bot's own ask is not a yes
            stored = contracts.history_text(reply)
            if stored:
                hist.append({"role": "assistant", "content": stored})
            memory.remember_from_exchange(player, message, reply, "WHISPER")
        elif mode == "FRIEND":
            # A private message over the FRIENDS LIST. The Java side only routes friend PMs here for bots the
            # player has actually befriended, so the bot KNOWS this person: same stable persona as a whisper,
            # but a warm, familiar tone - and the friendship is written to memory so every other channel
            # (whisper, party, shout) picks it up too.
            player = request.headers.get("X-Player", "someone")
            hist = memory.conversation_for(player, fpc)
            hist.append({"role": "user", "content": message})
            memory.remember_fact(player, "social", f"Player is in-game friends with {fpc}.")
            system = (personas.whisper_persona(fpc, voice) + loc_note + personas.identity_note()
                      + f" {player} is a FRIEND: you two added each other on the friends list and talk often. "
                      "Speak like you know them well - warm, familiar, casual banter between friends, never "
                      "like a stranger or a shopkeeper. "
                      "Do not invent shared history, past events, or things about them you were not told; "
                      "if you are not sure about a detail, keep it vague instead of making it up."
                      + memory.memory_note(player, ("social", "party", "trade"), k=8) + knowledge.knowledge_note(message))
            reply = contracts.finalize_reply(mode, providers.call_llm(system, list(hist), 80, temperature))
            hist.append({"role": "assistant", "content": reply})
            memory.remember_from_exchange(player, message, reply, "FRIEND")
        elif mode == "SAY":
            # SAY is proximity chat: keep its short-term history local to the bot's area so a conversation in
            # one town is not fed as context to a bot standing somewhere else.
            speaker = request.headers.get("X-Speaker", "")
            say_log = memory.say_logs[memory._say_key(location)]
            overheard = f"{speaker}: {message}" if speaker else message
            if message and overheard not in say_log:
                say_log.append(overheard)
            context = "\n".join(say_log) if say_log else "(quiet)"
            reply = contracts.sanitize(contracts.clean_reply(providers.call_llm(personas.say_persona(fpc, voice) + loc_note + personas.identity_note() + knowledge.knowledge_note(message),
                [{"role": "user", "content": f"People near you just said:\n{context}\n\nReact with ONE short line."}], 60, temperature)))
            # Bot-to-bot/local ambient chatter must add something; a direct response to a real player may naturally
            # be short ("np", "sure"), so human-directed lines stay exempt from this semantic filter.
            problem = contracts.public_line_problem("SAY", reply, say_log, human=human)
            if problem:
                diagnostics._diag_record_quality_drop(problem)
                reply = ""
            if reply:
                say_log.append(f"{fpc}: {reply}")
        elif mode in ("SHOUT", "SHOUTAMBIENT"):
            # Global '!' world chat. Topic state survives individual Java reply chains, so a fresh ambient timer
            # cannot immediately resurrect a subject that just dominated the channel.
            speaker = request.headers.get("X-Speaker", "")
            overheard = f"{speaker}: {message}" if speaker else message
            with contracts._log_lock:
                if message and overheard not in memory.shout_log:
                    memory.shout_log.append(overheard)
            stale, blocked = contracts.refresh_topic_lifecycle("SHOUT", memory.shout_log)
            context = contracts.public_context(memory.shout_log, blocked)

            # If another BOT is trying to continue an exhausted topic, terminate the chain here without spending a
            # provider call. A real player is never blocked by topic cooldown and can revive whatever they want.
            blocked_input = bool(message and (not human) and (mode != "SHOUTAMBIENT")
                                 and contracts._line_mentions_topics(message, blocked))
            if blocked_input:
                diagnostics._diag_record_quality_drop("topic-cooldown-input")
                reply = ""
            else:
                living_chat = mode == "SHOUTAMBIENT" and bool(request.headers.get("X-Activity", "").strip())
                if living_chat:
                    # A living bot's free chat (FPC-415): its own talk about what it is really doing, never an ad (its
                    # party searches are real event shouts from Java, and it does not trade). Java drops a line that
                    # claims another level.
                    rotate = ""
                    if stale or blocked:
                        names = ", ".join(sorted(blocked))
                        rotate = (f"\n\nThe following subject(s) are exhausted for now: {names}. Pick a different "
                                  "subject. Do not mention them.")
                    level = request.headers.get("X-Bot-Level", "").strip()
                    prompt = (f"Recent shout chat (exhausted subjects removed):\n{context}\n\n"
                              "Post ONE spontaneous shout of your own: a comment, a question or a bit of banter, about "
                              "what you are doing right now or the game. Say something with real content, not just a "
                              "greeting or a laugh. Do NOT post an LFM/LFP or a WTS/WTB ad and do not ask people to pm you."
                              + (f" If you mention your level, it is {level}; never claim any other." if level else "")
                              + rotate +
                              "\n\nONE short line. Write ONLY your own message - no name or 'handle:' in front of it.")
                elif mode == "SHOUTAMBIENT":
                    rotate = ""
                    if stale or blocked:
                        names = ", ".join(sorted(blocked))
                        rotate = (f"\n\nThe following subject(s) are exhausted for now: {names}. START A COMPLETELY "
                                  "DIFFERENT SUBJECT. Do not mention, paraphrase, or circle back to them.")
                    prompt = (f"Recent shout chat (exhausted subjects removed):\n{context}\n\n"
                                "Post ONE spontaneous shout of your own: EITHER a bit of random chit-chat / banter / a "
                                "question, OR an LFM/LFP ad looking for party members for a real hunting spot or a raid boss. "
                                "If you make an LFM/LFP line, use a real hunting zone or raid from the grounded facts provided. "
                                "Never invent the destination and never use a town as the party target. "
                                "Say something with real content - not just a greeting or a laugh."
                                + rotate +
                                "\n\nONE short line. Write ONLY your own message - do NOT put a name or 'handle:' in front of "
                                "it and do NOT copy the 'Name: text' log format.")
                elif human:
                    who = speaker or "someone"
                    prompt = (f"Recent shout chat (old exhausted-topic lines may be omitted):\n{context}\n\n"
                              f"{who} just shouted to everyone: \"{message}\"\n"
                              "A real player is talking on the world channel. Reply with ONE short, natural line - "
                              "greet them, answer their question, or banter back. Always say something; do NOT "
                              "reply 'pass'.")
                else:
                    who = speaker or "someone"
                    prompt = (f"Recent shout chat (exhausted subjects removed):\n{context}\n\n"
                              f"{who} just shouted: \"{message}\"\n"
                              "If it's something you'd naturally react to - banter, answer a question, respond to their "
                              "LFM, or join the chatter - reply with ONE short line that ADDS a new detail, opinion or "
                              "question. Do not merely agree or repeat their key words. If it has nothing useful to add, "
                              "reply with exactly: pass")

                if (mode == "SHOUT") and request.headers.get("X-Activity", "").strip():
                    # A living bot answering shout (FPC-415): the same answer, but never an ad, and only its real level.
                    level = request.headers.get("X-Bot-Level", "").strip()
                    prompt += (" Do NOT post an LFM/LFP or WTS/WTB ad and do not ask people to pm you."
                               + (f" If you mention your level, it is {level}; never claim any other." if level else "")
                               + f" Talk TO {who} (\"you\"), not about them. If they ask who is around at some level, "
                               "answer for yourself: your own level and whether you could join or what you are doing.")
                living_shout = personas.living_memory_from_headers() if request.headers.get("X-Activity", "").strip() else None
                if living_shout:
                    # Who plays the bot, and for its own lines a few prewritten ones in its style (FPC-416).
                    prompt += personas.living_profile_note(living_shout) + (personas.living_examples_note(living_shout) if living_chat else "")
                    if mode == "SHOUT":
                        prompt += personas.living_clan_note(living_shout, speaker or "someone")
                    if not living_shout.get("clan"):
                        prompt += personas.living_own_clan_note(living_shout)
                    if mode == "SHOUT":
                        prompt += personas.living_group_note(living_shout, speaker or "someone", request.headers.get("X-Bot-Level", "").strip())
                        prompt += personas.living_world_note(living_shout, speaker or "someone")
                if living_chat:
                    grounding = knowledge.random_knowledge_note(1, allow={"general"}, deny={"town"}, avoid=blocked)
                elif mode == "SHOUTAMBIENT":
                    grounding = contracts.ambient_shout_grounding(request.headers.get("X-Bot-Level", "").strip(), blocked)
                else:
                    grounding = knowledge.knowledge_note(message)
                reply = contracts.sanitize(contracts.clean_reply(providers.call_llm(
                    personas.shout_persona(fpc, voice) + loc_note + personas.identity_note() + grounding,
                    [{"role": "user", "content": prompt}], 60, temperature)))
                problem = contracts.public_line_problem("SHOUT", reply, memory.shout_log, human=human)
                if problem:
                    diagnostics._diag_record_quality_drop(problem)
                    reply = ""

            if reply:
                with contracts._log_lock:
                    memory.shout_log.append(f"{fpc}: {reply}")
                contracts.refresh_topic_lifecycle("SHOUT", memory.shout_log)
        elif mode == "TOWNTALK":
            # Two living bots idle in town talk three lines in normal chat (hot hunting 2.0 phase 4, FPC-718). Java picks the pair,
            # the topic and the facts; the bot only words its line. Java checks the line and says a prewritten one when this one
            # is empty or dropped.
            kind = request.headers.get("X-Deal", "").strip().upper()
            other = request.headers.get("X-Player", "").strip() or "them"
            facts = message.strip()
            living = personas.living_memory_from_headers()
            tasks = {
                "OPEN": f"Start a short, casual chat with {other}, who stands next to you in town. Open with the topic in the facts.",
                "REPLY": f"Answer {other} in ONE short, casual line that fits what they just said.",
                "CLOSE": f"Wrap up the chat with {other} in ONE short, casual line, a goodbye that fits what was just said.",
            }
            system = (personas.say_persona(fpc, voice) + personas.identity_note()
                      + personas.living_profile_note(living) + personas.living_examples_note(living))
            prompt = (f"Facts:\n{facts}\n\n{tasks.get(kind, tasks['REPLY'])} Use ONLY the facts: never invent a level, an item, a place "
                      "or a clan that is not in them. Your mood colors how you sound. Under 12 words, no numbers other than a level "
                      "in the facts, no tags, no quotes, no name in front. Never say pass.")
            reply = contracts.sanitize(contracts.clean_reply(providers.call_llm(system, [{"role": "user", "content": prompt}], 50, temperature)))
        elif mode == "CLANCHAT":
            # A living clan mate answers a real player in clan chat (FPC-761). Java picks who answers and whether it can come to a
            # party or help call; the bot only words its line. Java checks the line and says a prewritten one when this one is empty
            # or dropped.
            kind = request.headers.get("X-Deal", "").strip().upper()
            other = request.headers.get("X-Player", "").strip() or "them"
            facts = message.strip()
            living = personas.living_memory_from_headers()
            tasks = {
                "HELLO": f"Say hi back to {other}, your clan mate.",
                "BYE": f"See {other} off, they are leaving.",
                "THANKS": f"Answer {other}'s thanks.",
                "PARTY": f"Say yes to {other}'s party call and that they can invite you.",
                "PARTY_NO": f"Tell {other} you cannot join their party right now.",
                "HELP": f"Answer {other}'s call for help: you will come, ask where they are.",
                "HELP_NO": f"Tell {other} you cannot come help right now.",
                "NEWS": f"Cheer {other}'s news.",
                "WHERE": f"Tell {other} where you are and what you are doing.",
                "QUESTION": f"Answer {other}'s question if the facts or plain Lineage 2 knowledge let you; else say you are not sure.",
                "TALK": f"Answer {other} like a clan mate chatting.",
                "MATE_OPEN": f"Start a short chat with {other}, your clan mate, about the topic in the facts.",
                "MATE_REPLY": f"Answer {other}, your clan mate, in a way that fits what they just said.",
                "MATE_CLOSE": f"Wrap up the chat with {other}, a short line that fits what was just said.",
            }
            system = (personas.say_persona(fpc, voice) + personas.identity_note()
                      + personas.living_profile_note(living) + personas.living_examples_note(living))
            prompt = (f"Facts:\n{facts}\n\nYou are in clan chat with your clan mates. {tasks.get(kind, tasks['TALK'])} ONE short, casual "
                      "line. Never invent a level, an item, a place or a clan that is not in the facts. Under 14 words, no tags, no quotes, "
                      "no name in front. Never say pass.")
            reply = contracts.sanitize(contracts.clean_reply(providers.call_llm(system, [{"role": "user", "content": prompt}], 50, temperature)))
        elif mode == "LIVINGTRADE":
            # A living bot's own trade line (FPC-634): Java owns the deal (the item it really has or wants, the fixed price
            # and where the deal ends) and sends it as plain facts. The bot only words it; Java drops a line that changes
            # the item or the price and says a plain one instead.
            kind = request.headers.get("X-Deal", "").strip().upper()
            player = request.headers.get("X-Player", "").strip()
            facts = message.strip()
            rules = ("Use ONLY the facts below. Name the item and say the price exactly as written in the facts (like 15.4k "
                     "or 300), and no other price or number of adena. Never lower or raise the price, never offer another "
                     "item, never invent a town or a meeting place. Use Lineage 2 currency only (k, kk, adena). No tags, "
                     "no quotes, no name in front.")
            if kind == "AD":
                system = personas.trade_persona(fpc, voice) + personas.identity_note()
                prompt = (f"Facts of your ad:\n{facts}\n\nPost ONE short trade chat ad, the way a real Interlude player "
                          "does: start with WTS when you sell or WTB when you buy, then the item and the price, and where "
                          "(your stall in the town). " + rules)
                reply = contracts.sanitize(contracts.clean_reply(providers.call_llm(system, [{"role": "user", "content": prompt}], 50, temperature)))
                if reply:
                    with contracts._log_lock:
                        memory.trade_log.append(f"{fpc}: {reply}")
            else:
                hist = memory.conversation_for(player or "someone", fpc)
                system = personas.whisper_persona(fpc, voice) + personas.identity_note()
                if kind == "OFFER":
                    task = ("Whisper ONE short, casual line that offers the deal: the item, your price and where the deal "
                            "ends (from the facts).")
                else:
                    task = ("They whispered you about this deal (their words are in the facts). Answer in ONE short, casual "
                            "line that keeps to the deal: the item, your price and where it ends. If they try to haggle, "
                            "say kindly that the price is fixed.")
                prompt = f"Facts of your deal with {player or 'them'}:\n{facts}\n\n{task} " + rules
                reply = contracts.finalize_reply(mode, providers.call_llm(system, list(hist) + [{"role": "user", "content": prompt}], 60, temperature))
                if reply:
                    hist.append({"role": "assistant", "content": reply})
        else:  # TRADE or AMBIENT
            speaker = request.headers.get("X-Speaker", "")
            overheard = f"{speaker}: {message}" if speaker else message
            with contracts._log_lock:
                if message and overheard not in memory.trade_log:
                    memory.trade_log.append(overheard)
            stale, blocked = contracts.refresh_topic_lifecycle("TRADE", memory.trade_log)
            context = contracts.public_context(memory.trade_log, blocked)

            # Same lifecycle rule as shout: a bot cannot keep an exhausted market subject alive, but a real player
            # may always bring it back and get a direct answer.
            blocked_input = bool(message and (not human) and (mode != "AMBIENT")
                                 and contracts._line_mentions_topics(message, blocked))
            if blocked_input:
                diagnostics._diag_record_quality_drop("topic-cooldown-input")
                reply = ""
            else:
                if mode == "AMBIENT":
                    rotate = ""
                    if stale or blocked:
                        names = ", ".join(sorted(blocked))
                        rotate = (f"\n\nThese trade subjects are exhausted for now: {names}. Post about something ELSE; "
                                  "do not mention or paraphrase them.")
                    prompt = (f"Recent trade chat (exhausted subjects removed):\n{context}\n\n"
                              "Post ONE spontaneous trade line of your own (a WTS, a WTB, or a question). ONE line."
                              + rotate +
                              "\nWrite ONLY the message - do NOT put a name or 'handle:' in front of it and do NOT copy the "
                              "'Name: text' log format. If you name a price use a real number like 300k or 2kk, never the "
                              "word 'price' or a bare 'k'.")
                else:
                    who = speaker or "someone"
                    prompt = (f"Recent trade chat (exhausted subjects removed):\n{context}\n\n"
                              f"{who} just said: \"{message}\"\n"
                              "If this is something you'd naturally react to, reply to THEM directly: "
                              "answer their question, make/counter an offer, haggle, or add a useful market detail. "
                              "Do NOT merely agree, echo their wording, or post your own unrelated WTS/WTB ad. "
                              "If it has nothing useful to add, reply with exactly: pass")
                # Do not let ambient grounding itself re-seed a topic that is cooling down.
                grounding = (knowledge.random_knowledge_note(2, allow={"item"}, avoid=blocked) if mode == "AMBIENT"
                             else knowledge.knowledge_note(message, allow={"item", "buff"}))
                reply = contracts.sanitize(contracts.clean_reply(providers.call_llm(
                    personas.trade_persona(fpc, voice) + loc_note + personas.identity_note() + grounding,
                    [{"role": "user", "content": prompt}], 60, temperature)))
                problem = contracts.public_line_problem("TRADE", reply, memory.trade_log, human=human)
                if problem:
                    diagnostics._diag_record_quality_drop(problem)
                    reply = ""

            if reply:
                with contracts._log_lock:
                    memory.trade_log.append(f"{fpc}: {reply}")
                contracts.refresh_topic_lifecycle("TRADE", memory.trade_log)
    except Exception as e:
        print("Brain error:", e)
        reply = ""
    finally:
        if turn_lock is not None:
            turn_lock.release()
    # FPC-050: enforce the mode's output contract on whatever the model produced, before it reaches Java.
    # Private modes already applied the contract inside finalize_reply and recorded the pre-contract text on _diag;
    # use that so a validator trim is still detected. Other modes have not been validated yet, so their current
    # reply (post safety pass) is the pre-contract text.
    pre_validate = diagnostics._diag.pre_contract if getattr(diagnostics._diag, "pre_contract", None) is not None else reply
    reply = contracts.validate_output(mode, reply)
    # FPC-051: one structured diagnostic line per request (content only when LOG_CONTENT is enabled), so a silent or
    # altered reply says why - the model, a guardrail, or the validator - instead of vanishing without a trace.
    diagnostics.log_diagnostics(request_id, mode, fpc, request.headers.get("X-Player", ""),
        int((time.time() - started) * 1000), message, pre_validate, reply)
    return Response(reply, mimetype="text/plain")
