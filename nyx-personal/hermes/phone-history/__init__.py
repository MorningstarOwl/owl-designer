"""The copies Hermes keeps of what the phone asked. "[[history 30 id,id]]" from the phone deletes those conversations and says how
many days the rest may stay (0: a day, -1: for good). Nothing is ever deleted before the phone has said so once.

Hermes's own clean-up isn't enough here: it leaves conversations from the API alone, since nothing ever ends them, and it doesn't
know the second database, response_store.db, where each answer lies with everything said before it. No words in the log."""
import json, logging, os, re, sqlite3, sys, threading, time, types

log = logging.getLogger(__name__)
START = re.compile(r"\s*(?:\[phone:[^\]\n]*\]\s*)?\[\[history\b")
ASK = re.compile(r"\s*(?:\[phone:[^\]\n]*\]\s*)?\[\[history (-?\d{1,4}) ((?:[\w.:-]{6,80})?(?:,[\w.:-]{6,80}){0,39})\]\]\s*")
RESULT = "gateway.admission.result.v1."
HOUR = 3600
_one = threading.Lock()


def home():
    here = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))      # <profile>/plugins/phone-history
    return here if os.path.exists(os.path.join(here, "state.db")) else None


def _db(name):
    c = sqlite3.connect(f"file:{os.path.join(home(), name)}?mode=rw", uri=True, timeout=15)
    c.execute("PRAGMA secure_delete=ON")
    return c


def delete(ids):
    """Each conversation with all its answers. Returns those that are being answered right now: they are asked for again later."""
    from hermes_constants import reset_hermes_home_override, set_hermes_home_override
    from persistence_assembly import open_persistence, profile_scope
    from session_retention import after_sessions_removed
    from gateway.session_ingress_media import native_inputs_root
    from pathlib import Path
    busy, at = [], Path(home())
    token = set_hermes_home_override(str(at))
    try:
        store = open_persistence(profile_scope(home=at))
        try:
            for i in ids:
                db = _db("state.db")
                try:
                    if (r := db.execute("SELECT source FROM sessions WHERE id=?", (i,)).fetchone()) and r[0] != "api_server":
                        continue                            # not one of the phone's
                    turns = [x for x, in db.execute("SELECT admission_id FROM session_admissions WHERE target_session_id=?", (i,))]
                finally:
                    db.close()
                try:
                    gone = store.sessions.delete(i, refuse_guarded=True, include_compression_chain=True, media_root=str(native_inputs_root()))
                    after_sessions_removed(store, at, gone, reason="delete", primary=i, sessions_dir=at / "sessions")
                except Exception as e:
                    log.warning("phone-history: %s", type(e).__name__)
                    busy.append(i)
                    continue
                db = _db("state.db")
                try:                                         # its last words stay a week for a repeated request, which the phone never makes
                    for x in turns:
                        db.execute("UPDATE state_meta SET value=json_set(value,'$.result.final_response','') WHERE key=? AND json_valid(value)", (RESULT + x,))
                    db.commit()
                finally:
                    db.close()
                answers("json_extract(data,'$.session_id')=?", i)
        finally:
            store.close()
    finally:
        reset_hermes_home_override(token)
    for f in ("state.db", "response_store.db"):               # or words stay readable in the files
        try:
            db = _db(f)
            db.execute("PRAGMA busy_timeout=2000")
            for t, in db.execute("SELECT name FROM sqlite_master WHERE sql LIKE 'CREATE VIRTUAL TABLE%fts5%'").fetchall():
                db.execute(f"INSERT INTO {t}({t}) VALUES('optimize')")     # the word index only marks words as deleted until then
            db.commit()
            db.execute("PRAGMA wal_checkpoint(TRUNCATE)").fetchall()
            db.close()
        except sqlite3.Error as e:
            log.info("phone-history: checkpoint %s", type(e).__name__)
    return busy


def answers(where, *args):
    db = _db("response_store.db")
    try:
        db.execute(f"DELETE FROM conversations WHERE response_id IN (SELECT response_id FROM responses WHERE {where})", args)
        db.execute(f"DELETE FROM responses WHERE {where}", args)
        db.commit()
    finally:
        db.close()


def settings():
    try:
        return json.load(open(os.path.join(home(), "phone-history.json")))
    except (OSError, ValueError):
        return {}


def save(**new):
    f = os.path.join(home(), "phone-history.json")
    with open(f + ".new", "w") as o:
        json.dump({**settings(), **new}, o)
    os.replace(f + ".new", f)


def old(days, now=None):
    """The phone's conversations nobody has touched for that many days."""
    db = _db("state.db")
    try:
        return [i for i, in db.execute("SELECT id FROM sessions WHERE source='api_server' AND MAX(started_at, COALESCE(last_activity_at, 0)) < ? ORDER BY started_at",
                                       ((now or time.time()) - max(days, 1) * 86400,))]
    finally:
        db.close()


def sweep(now=None):
    days = settings().get("keep")
    if days is None or days < 0:
        return 0
    cutoff = (now or time.time()) - max(days, 1) * 86400
    ids = old(days, now)
    left = delete(ids) if ids else []
    answers("accessed_at < ?", cutoff)
    d = os.path.join(home(), "sessions")
    for f in os.listdir(d) if os.path.isdir(d) else ():        # what Hermes writes down when a request goes wrong
        p = os.path.join(d, f)
        if f.startswith("request_dump_") and os.path.getmtime(p) < cutoff:
            os.remove(p)
    save(swept=int(now or time.time()))
    if ids:
        log.info("phone-history: %d old conversations deleted", len(ids) - len(left))
    return len(ids) - len(left)


def answer(text):
    m = ASK.fullmatch(text)
    if not m or int(m[1]) < -1:
        return {"error": "not understood"}
    ids = [i for i in m[2].split(",") if i]
    with _one:
        if settings().get("keep") != int(m[1]):
            save(keep=int(m[1]))
        return {"ok": True, "busy": delete(ids) if ids else []}


def on_message(user_message="", **_):
    text = user_message
    if isinstance(text, list):
        text = next((p.get("text") for p in text if isinstance(p, dict) and p.get("text")), "")
    if not isinstance(text, str) or not START.match(text):
        return None
    try:
        out = answer(text)
    except Exception as e:
        log.warning("phone-history: %s", type(e).__name__)
        out = {"error": "failed"}
    return {"action": "block", "message": json.dumps(out)}


def _daily(mine, state):
    while state.turn == mine:                                 # until the plugin is loaded again
        try:
            if time.time() - settings().get("swept", 0) > 20 * HOUR:
                with _one:
                    sweep()
        except Exception as e:
            log.warning("phone-history: sweep %s", type(e).__name__)
        for _ in range(60):
            time.sleep(HOUR / 60)
            if state.turn != mine:
                return


def register(ctx):
    ctx.register_hook("pre_llm_call", on_message)
    state = sys.modules.setdefault("_phone_history", types.ModuleType("_phone_history"))
    state.turn = getattr(state, "turn", 0) + 1
    if home():
        threading.Thread(target=_daily, args=(state.turn, state), name="phone-history", daemon=True).start()
