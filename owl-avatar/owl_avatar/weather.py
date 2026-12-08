"""The weather and her mood, from Home Assistant's REST API (standard library only).

  OWL_AVATAR_HA_URL       http://192.168.1.172:8123 (install.sh copies Hermes's HASS_URL)
  OWL_AVATAR_HA_TOKEN     a long-lived access token (install.sh copies Hermes's HASS_TOKEN); never logged
  OWL_AVATAR_WEATHER      the weather entity; default weather.openweathermap, else the first weather.* HA has
  OWL_AVATAR_HOT          hot from this temperature up (in the entity's unit; default 28 °C / 82 °F)
  OWL_AVATAR_MOOD_ENTITY  her mood (later): an entity whose state is a word such as "cozy"

The weather is read every 10 minutes, the mood every 30 s. Weather older than an hour counts as unknown.
"""
import json, threading, time, urllib.error, urllib.parse, urllib.request

WEATHER_EVERY, MOOD_EVERY, STALE = 600, 30, 3600
RAIN = {"rainy", "pouring", "lightning-rainy"}
SNOW = {"snowy", "snowy-rainy"}


class HomeAssistant(threading.Thread):
    def __init__(self, url, token, weather=None, hot=None, mood_entity=None, log=print):
        super().__init__(daemon=True, name="home-assistant")
        self.url, self.token = (url or "").rstrip("/"), token or ""
        self.entity, self.hot, self.mood_entity, self.log = weather or "", hot, mood_entity or "", log
        self.lock = threading.Lock()
        self.weather, self.weather_at, self.mood = None, 0.0, None
        self._stop = threading.Event()
        self._wake = threading.Event()

    @property
    def enabled(self):
        return bool(self.url and self.token)

    def _get(self, path):
        req = urllib.request.Request(self.url + path, headers={"Authorization": f"Bearer {self.token}",
                                                               "Content-Type": "application/json"})
        with urllib.request.urlopen(req, timeout=10) as r:
            return json.load(r)

    def _state(self, entity):
        return self._get("/api/states/" + urllib.parse.quote(entity))

    def _find_weather(self):
        wanted = self.entity or "weather.openweathermap"
        try:
            self._state(wanted)
            return wanted
        except urllib.error.HTTPError as e:
            if e.code != 404:
                raise
        names = sorted(s["entity_id"] for s in self._get("/api/states") if s["entity_id"].startswith("weather."))
        if names:
            self.log(f"weather: {wanted} not found; using {names[0]}")
            return names[0]
        self.log("weather: Home Assistant has no weather entity")
        return None

    def _read_weather(self):
        if not self.entity:
            self.entity = self._find_weather() or ""
            if self.entity:
                self.log(f"weather: {self.entity}")
        if not self.entity:
            return
        s = self._state(self.entity)
        a = s.get("attributes", {})
        unit = a.get("temperature_unit") or "°C"
        w = {"condition": s.get("state"), "temperature": a.get("temperature"), "unit": unit}
        with self.lock:
            changed = self.weather is None or self.weather["condition"] != w["condition"]
            self.weather, self.weather_at = w, time.time()
        if changed:
            self.log(f"weather: {w['condition']}, {w['temperature']} {unit}")

    def _read_mood(self):
        s = self._state(self.mood_entity)
        with self.lock:
            self.mood = s.get("state") if s.get("state") not in (None, "unknown", "unavailable", "") else None

    def run(self):
        if not self.enabled:
            self.log("weather: no Home Assistant address or token (OWL_AVATAR_HA_URL, OWL_AVATAR_HA_TOKEN)")
            return
        next_weather = next_mood = 0.0
        while not self._stop.is_set():
            now = time.time()
            if now >= next_weather:
                try:
                    self._read_weather()
                    next_weather = now + WEATHER_EVERY
                except Exception as e:                     # keep trying, less often
                    self.log(f"weather: {type(e).__name__}: {e}")
                    next_weather = now + 120
            if self.mood_entity and now >= next_mood:
                try:
                    self._read_mood()
                except Exception as e:
                    self.log(f"mood: {type(e).__name__}: {e}")
                next_mood = now + MOOD_EVERY
            self._stop.wait(min(next_weather, next_mood if self.mood_entity else next_weather) - time.time())

    def stop(self):
        self._stop.set()

    # ------------------------------------------------------------------ reading
    def snapshot(self, now=None):
        """{'condition', 'temperature', 'unit'} or None (unknown or older than an hour)."""
        with self.lock:
            if self.weather and (now or time.time()) - self.weather_at < STALE:
                return dict(self.weather)
        return None

    def get_mood(self):
        with self.lock:
            return self.mood

    def kind(self, now=None):
        """'rain' | 'snow' | 'hot' | None: which weather scene fits now."""
        w = self.snapshot(now)
        if not w:
            return None
        if w["condition"] in RAIN:
            return "rain"
        if w["condition"] in SNOW:
            return "snow"
        t = w.get("temperature")
        if w["condition"] == "sunny" and isinstance(t, (int, float)):
            hot = self.hot if self.hot is not None else (82 if "F" in w["unit"] else 28)
            if t >= hot:
                return "hot"
        return None
