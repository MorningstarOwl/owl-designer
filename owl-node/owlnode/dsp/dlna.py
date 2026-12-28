"""The network side of a DLNA player block: a UPnP MediaRenderer:1 that music apps (Symfonium, BubbleUPnP, ...) find and drive.
dlna_audio.py has the player behind it and the process.

  SSDP    answers searches on udp/1900, says hello every few minutes and goodbye at the end
  HTTP    /device.xml, /<service>.xml, POST /<service>/control (SOAP), SUBSCRIBE /<service>/event (GENA)

UPnP has no keys: whatever is on this network may play here, stop it and set its volume. What it can't do: read or write files here
(only http and https are played, and nothing from this machine itself), have events sent to a third machine (they go back to whoever
subscribed), or be driven by a web page (the SOAPACTION header is required, which browsers don't send across sites, and so is our own
address as Host). Addresses are never logged: a music server's often hold its access token.
"""
from __future__ import annotations

import http.client
import http.server
import ipaddress
import queue
import random
import re
import secrets
import select
import socket
import struct
import threading
import time
import urllib.parse
import uuid
import xml.etree.ElementTree as ET
from xml.sax.saxutils import escape

GROUP, SSDP_PORT = "239.255.255.250", 1900
SERVER = "Linux/6 UPnP/1.0 owl-node/1"
DEVICE = "urn:schemas-upnp-org:device:MediaRenderer:1"
MAX_AGE, HELLO_S = 1800, 240
MAX_BODY, MAX_SUBS, MAX_CALLS = 256 * 1024, 16, 24
MIMES = ("flac x-flac mpeg mp3 mp4 x-m4a m4a aac aacp x-aac vnd.dlna.adts ogg x-ogg opus vorbis wav x-wav wave vnd.wave aiff x-aiff x-ms-wma "
         "x-ape x-wavpack").split()
SINK = ",".join([f"http-get:*:audio/{m}:*" for m in MIMES] + ["http-get:*:application/ogg:*"]
                + [f"http-get:*:audio/L16;rate={r};channels=2:*" for r in (44100, 48000)])


class Fault(Exception):
    """A UPnP error: number and text."""


def hms(s) -> str:
    s = max(0, int(s or 0))
    return f"{s // 3600}:{s // 60 % 60:02d}:{s % 60:02d}"


def seconds(t: str) -> float:
    m = re.fullmatch(r"\+?(\d+):([0-5]?\d):([0-5]?\d(?:\.\d+)?)", t.strip())
    if not m:
        raise Fault(711, "Illegal seek target")
    return int(m[1]) * 3600 + int(m[2]) * 60 + float(m[3])


def playable(url: str, own: str) -> str:
    """The address, if a player may open it: http(s), and not something on this machine."""
    u = urllib.parse.urlsplit(url.strip())
    try:
        if u.scheme.lower() not in ("http", "https") or not u.hostname:
            raise Fault(716, "Resource not found")
        found = {ipaddress.ip_address(a[4][0]) for a in socket.getaddrinfo(u.hostname, u.port or 80, socket.AF_INET, socket.SOCK_STREAM)}
    except (OSError, ValueError):
        raise Fault(716, "Resource not found") from None
    if any(a.is_loopback or a.is_link_local or a.is_multicast or a.is_unspecified or str(a) == own for a in found):
        raise Fault(716, "Resource not found")
    return url.strip()


# ---------------------------------------------------------------------------- the services
# service -> (type version, {action: ([(in, variable)], [(out, variable)])}, {variable: (type, allowed values or range, evented)})
I4, UI2, UI4, STR, BOOL = "i4", "ui2", "ui4", "string", "boolean"
ID = ("InstanceID", "A_ARG_TYPE_InstanceID")
CH = ("Channel", "A_ARG_TYPE_Channel")
SERVICES = {
    "AVTransport": ({
        "SetAVTransportURI": ([ID, ("CurrentURI", "AVTransportURI"), ("CurrentURIMetaData", "AVTransportURIMetaData")], []),
        "SetNextAVTransportURI": ([ID, ("NextURI", "NextAVTransportURI"), ("NextURIMetaData", "NextAVTransportURIMetaData")], []),
        "GetMediaInfo": ([ID], [("NrTracks", "NumberOfTracks"), ("MediaDuration", "CurrentMediaDuration"), ("CurrentURI", "AVTransportURI"),
                                ("CurrentURIMetaData", "AVTransportURIMetaData"), ("NextURI", "NextAVTransportURI"),
                                ("NextURIMetaData", "NextAVTransportURIMetaData"), ("PlayMedium", "PlaybackStorageMedium"),
                                ("RecordMedium", "RecordStorageMedium"), ("WriteStatus", "RecordMediumWriteStatus")]),
        "GetTransportInfo": ([ID], [("CurrentTransportState", "TransportState"), ("CurrentTransportStatus", "TransportStatus"),
                                    ("CurrentSpeed", "TransportPlaySpeed")]),
        "GetPositionInfo": ([ID], [("Track", "CurrentTrack"), ("TrackDuration", "CurrentTrackDuration"), ("TrackMetaData", "CurrentTrackMetaData"),
                                   ("TrackURI", "CurrentTrackURI"), ("RelTime", "RelativeTimePosition"), ("AbsTime", "AbsoluteTimePosition"),
                                   ("RelCount", "RelativeCounterPosition"), ("AbsCount", "AbsoluteCounterPosition")]),
        "GetDeviceCapabilities": ([ID], [("PlayMedia", "PossiblePlaybackStorageMedia"), ("RecMedia", "PossibleRecordStorageMedia"),
                                         ("RecQualityModes", "PossibleRecordQualityModes")]),
        "GetTransportSettings": ([ID], [("PlayMode", "CurrentPlayMode"), ("RecQualityMode", "CurrentRecordQualityMode")]),
        "GetCurrentTransportActions": ([ID], [("Actions", "CurrentTransportActions")]),
        "Stop": ([ID], []), "Play": ([ID, ("Speed", "TransportPlaySpeed")], []), "Pause": ([ID], []), "Next": ([ID], []), "Previous": ([ID], []),
        "Seek": ([ID, ("Unit", "A_ARG_TYPE_SeekMode"), ("Target", "A_ARG_TYPE_SeekTarget")], []),
    }, {
        "TransportState": (STR, ["STOPPED", "PLAYING", "TRANSITIONING", "PAUSED_PLAYBACK", "NO_MEDIA_PRESENT"]),
        "TransportStatus": (STR, ["OK", "ERROR_OCCURRED"]), "TransportPlaySpeed": (STR, ["1"]),
        "PlaybackStorageMedium": (STR, ["NONE", "NETWORK"]), "RecordStorageMedium": (STR, ["NOT_IMPLEMENTED"]),
        "PossiblePlaybackStorageMedia": (STR, None), "PossibleRecordStorageMedia": (STR, None), "PossibleRecordQualityModes": (STR, None),
        "CurrentPlayMode": (STR, ["NORMAL"]), "RecordMediumWriteStatus": (STR, ["NOT_IMPLEMENTED"]),
        "CurrentRecordQualityMode": (STR, ["NOT_IMPLEMENTED"]), "NumberOfTracks": (UI4, (0, 1)), "CurrentTrack": (UI4, (0, 1)),
        "CurrentTrackDuration": (STR, None), "CurrentMediaDuration": (STR, None), "CurrentTrackMetaData": (STR, None), "CurrentTrackURI": (STR, None),
        "AVTransportURI": (STR, None), "AVTransportURIMetaData": (STR, None), "NextAVTransportURI": (STR, None),
        "NextAVTransportURIMetaData": (STR, None), "RelativeTimePosition": (STR, None), "AbsoluteTimePosition": (STR, None),
        "RelativeCounterPosition": (I4, None), "AbsoluteCounterPosition": (I4, None), "CurrentTransportActions": (STR, None),
        "LastChange": (STR, None), "A_ARG_TYPE_SeekMode": (STR, ["REL_TIME", "ABS_TIME", "TRACK_NR"]), "A_ARG_TYPE_SeekTarget": (STR, None),
        "A_ARG_TYPE_InstanceID": (UI4, None),
    }),
    "RenderingControl": ({
        "ListPresets": ([ID], [("CurrentPresetNameList", "PresetNameList")]),
        "SelectPreset": ([ID, ("PresetName", "A_ARG_TYPE_PresetName")], []),
        "GetMute": ([ID, CH], [("CurrentMute", "Mute")]), "SetMute": ([ID, CH, ("DesiredMute", "Mute")], []),
        "GetVolume": ([ID, CH], [("CurrentVolume", "Volume")]), "SetVolume": ([ID, CH, ("DesiredVolume", "Volume")], []),
    }, {
        "PresetNameList": (STR, None), "Mute": (BOOL, None), "Volume": (UI2, (0, 100)), "LastChange": (STR, None),
        "A_ARG_TYPE_Channel": (STR, ["Master"]), "A_ARG_TYPE_InstanceID": (UI4, None), "A_ARG_TYPE_PresetName": (STR, ["FactoryDefaults"]),
    }),
    "ConnectionManager": ({
        "GetProtocolInfo": ([], [("Source", "SourceProtocolInfo"), ("Sink", "SinkProtocolInfo")]),
        "GetCurrentConnectionIDs": ([], [("ConnectionIDs", "CurrentConnectionIDs")]),
        "GetCurrentConnectionInfo": ([("ConnectionID", "A_ARG_TYPE_ConnectionID")], [
            ("RcsID", "A_ARG_TYPE_RcsID"), ("AVTransportID", "A_ARG_TYPE_AVTransportID"), ("ProtocolInfo", "A_ARG_TYPE_ProtocolInfo"),
            ("PeerConnectionManager", "A_ARG_TYPE_ConnectionManager"), ("PeerConnectionID", "A_ARG_TYPE_ConnectionID"),
            ("Direction", "A_ARG_TYPE_Direction"), ("Status", "A_ARG_TYPE_ConnectionStatus")]),
    }, {
        "SourceProtocolInfo": (STR, None), "SinkProtocolInfo": (STR, None), "CurrentConnectionIDs": (STR, None),
        "A_ARG_TYPE_ConnectionStatus": (STR, ["OK", "Unknown"]), "A_ARG_TYPE_ConnectionManager": (STR, None),
        "A_ARG_TYPE_Direction": (STR, ["Input", "Output"]), "A_ARG_TYPE_ProtocolInfo": (STR, None), "A_ARG_TYPE_ConnectionID": (I4, None),
        "A_ARG_TYPE_AVTransportID": (I4, None), "A_ARG_TYPE_RcsID": (I4, None),
    }),
}
EVENTED = {"LastChange", "SourceProtocolInfo", "SinkProtocolInfo", "CurrentConnectionIDs"}


def kind(service: str) -> str:
    return f"urn:schemas-upnp-org:service:{service}:1"


def scpd(service: str) -> str:
    actions, variables = SERVICES[service]

    def args(names, way):
        return "".join(f"<argument><name>{n}</name><direction>{way}</direction><relatedStateVariable>{v}</relatedStateVariable></argument>"
                       for n, v in names)

    def var(name, typ, allowed):
        a = ""
        if isinstance(allowed, tuple):
            a = f"<allowedValueRange><minimum>{allowed[0]}</minimum><maximum>{allowed[1]}</maximum><step>1</step></allowedValueRange>"
        elif allowed:
            a = "<allowedValueList>" + "".join(f"<allowedValue>{v}</allowedValue>" for v in allowed) + "</allowedValueList>"
        return (f'<stateVariable sendEvents="{"yes" if name in EVENTED else "no"}"><name>{name}</name><dataType>{typ}</dataType>{a}'
                "</stateVariable>")

    return ('<?xml version="1.0" encoding="utf-8"?>\n<scpd xmlns="urn:schemas-upnp-org:service-1-0"><specVersion><major>1</major><minor>0'
            "</minor></specVersion><actionList>"
            + "".join(f"<action><name>{n}</name><argumentList>{args(i, 'in')}{args(o, 'out')}</argumentList></action>"
                      for n, (i, o) in actions.items())
            + "</actionList><serviceStateTable>" + "".join(var(n, *v) for n, v in variables.items()) + "</serviceStateTable></scpd>")


class Renderer:
    """The device. `player` has: state, status, item, next (each None or .uri .meta .duration), volume, mute, position(), duration(), and
    set_item(uri, meta), set_next(uri, meta), play(), pause(), stop(), skip(), seek(s), set_volume(0-100), set_mute(bool)."""

    def __init__(self, player, name: str, ip: str, port: int, unique: str):
        self.player, self.name, self.ip, self.port = player, name, ip, port
        self.udn = "uuid:" + str(uuid.uuid5(uuid.NAMESPACE_URL, "owl-node-dlna:" + unique))
        self.subs: dict[str, Subscription] = {}
        self.lock = threading.Lock()

    # ---- what it says about itself
    def device(self) -> str:
        services = "".join(f"<service><serviceType>{kind(s)}</serviceType><serviceId>urn:upnp-org:serviceId:{s}</serviceId>"
                           f"<SCPDURL>/{s}.xml</SCPDURL><controlURL>/{s}/control</controlURL><eventSubURL>/{s}/event</eventSubURL></service>"
                           for s in SERVICES)
        return ('<?xml version="1.0" encoding="utf-8"?>\n<root xmlns="urn:schemas-upnp-org:device-1-0" xmlns:dlna="urn:schemas-dlna-org:device-1-0">'
                f"<specVersion><major>1</major><minor>0</minor></specVersion><device><deviceType>{DEVICE}</deviceType>"
                f"<friendlyName>{escape(self.name)}</friendlyName><manufacturer>Owl Designer</manufacturer><modelName>Owl Designer DLNA player"
                f"</modelName><modelNumber>1</modelNumber><UDN>{self.udn}</UDN><dlna:X_DLNADOC>DMR-1.50</dlna:X_DLNADOC>"
                f"<serviceList>{services}</serviceList></device></root>")

    # ---- what it is asked
    def act(self, service: str, action: str, a: dict) -> dict:
        p = self.player
        if a.get("InstanceID", "0") != "0":
            raise Fault(718, "Invalid InstanceID")
        if a.get("Channel", "Master") != "Master":
            raise Fault(402, "Invalid args")
        if service == "AVTransport":
            return self.transport(p, action, a)
        if action == "GetVolume":
            return {"CurrentVolume": p.volume}
        if action == "GetMute":
            return {"CurrentMute": int(p.mute)}
        if action == "SetVolume":
            if not re.fullmatch(r"\d{1,3}", a["DesiredVolume"]) or int(a["DesiredVolume"]) > 100:
                raise Fault(601, "Argument value out of range")
            p.set_volume(int(a["DesiredVolume"]))
        elif action == "SetMute":
            p.set_mute(a["DesiredMute"].lower() in ("1", "true", "yes"))
        elif action == "ListPresets":
            return {"CurrentPresetNameList": "FactoryDefaults"}
        elif action == "GetProtocolInfo":
            return {"Source": "", "Sink": SINK}
        elif action == "GetCurrentConnectionIDs":
            return {"ConnectionIDs": "0"}
        elif action == "GetCurrentConnectionInfo":
            return {"RcsID": 0, "AVTransportID": 0, "ProtocolInfo": "", "PeerConnectionManager": "", "PeerConnectionID": -1, "Direction": "Input",
                    "Status": "OK"}
        return {}

    def transport(self, p, action, a) -> dict:
        now, nxt = p.item, p.next
        uri, meta = (now.uri, now.meta) if now else ("", "")
        if action == "SetAVTransportURI":
            u = a["CurrentURI"]
            p.set_item(playable(u, self.ip) if u.strip() else "", a.get("CurrentURIMetaData", ""))
        elif action == "SetNextAVTransportURI":
            u = a["NextURI"]
            p.set_next(playable(u, self.ip) if u.strip() else "", a.get("NextURIMetaData", ""))
        elif action in ("Play", "Pause", "Stop"):
            getattr(p, action.lower())()
        elif action == "Next":
            p.skip()
        elif action == "Previous":
            p.seek(0)
        elif action == "Seek":
            if a["Unit"] in ("REL_TIME", "ABS_TIME"):
                p.seek(seconds(a["Target"]))
            elif a["Unit"] != "TRACK_NR":
                raise Fault(710, "Seek mode not supported")
        elif action == "GetTransportInfo":
            return {"CurrentTransportState": p.state, "CurrentTransportStatus": p.status, "CurrentSpeed": "1"}
        elif action == "GetPositionInfo":
            at = hms(p.position())
            return {"Track": int(bool(now)), "TrackDuration": hms(p.duration()), "TrackMetaData": meta, "TrackURI": uri, "RelTime": at, "AbsTime": at,
                    "RelCount": 2147483647, "AbsCount": 2147483647}
        elif action == "GetMediaInfo":
            return {"NrTracks": int(bool(now)), "MediaDuration": hms(p.duration()), "CurrentURI": uri, "CurrentURIMetaData": meta,
                    "NextURI": nxt.uri if nxt else "", "NextURIMetaData": nxt.meta if nxt else "", "PlayMedium": "NETWORK" if now else "NONE",
                    "RecordMedium": "NOT_IMPLEMENTED", "WriteStatus": "NOT_IMPLEMENTED"}
        elif action == "GetDeviceCapabilities":
            return {"PlayMedia": "NETWORK", "RecMedia": "NOT_IMPLEMENTED", "RecQualityModes": "NOT_IMPLEMENTED"}
        elif action == "GetTransportSettings":
            return {"PlayMode": "NORMAL", "RecQualityMode": "NOT_IMPLEMENTED"}
        elif action == "GetCurrentTransportActions":
            return {"Actions": self.actions()}
        return {}

    def actions(self) -> str:
        can = {"PLAYING": "Pause,Stop,Seek", "TRANSITIONING": "Pause,Stop", "PAUSED_PLAYBACK": "Play,Stop,Seek", "STOPPED": "Play"}
        return can.get(self.player.state, "") + (",Next" if self.player.next else "")

    # ---- what it tells its subscribers
    def variables(self, service: str) -> dict:
        p = self.player
        if service == "ConnectionManager":
            return {"SourceProtocolInfo": "", "SinkProtocolInfo": SINK, "CurrentConnectionIDs": "0"}
        if service == "RenderingControl":
            v = [f'<Volume channel="Master" val="{p.volume}"/><Mute channel="Master" val="{int(p.mute)}"/>']
            ns = "urn:schemas-upnp-org:metadata-1-0/RCS/"
        else:
            now, nxt = p.item, p.next
            vals = {"TransportState": p.state, "TransportStatus": p.status, "TransportPlaySpeed": "1", "NumberOfTracks": int(bool(now)),
                    "CurrentTrack": int(bool(now)), "CurrentTrackDuration": hms(p.duration()), "CurrentMediaDuration": hms(p.duration()),
                    "AVTransportURI": now.uri if now else "", "AVTransportURIMetaData": now.meta if now else "",
                    "CurrentTrackURI": now.uri if now else "", "CurrentTrackMetaData": now.meta if now else "",
                    "NextAVTransportURI": nxt.uri if nxt else "", "NextAVTransportURIMetaData": nxt.meta if nxt else "",
                    "CurrentTransportActions": self.actions()}
            v = [f'<{k} val="{escape(str(x), {chr(34): "&quot;"})}"/>' for k, x in vals.items()]
            ns = "urn:schemas-upnp-org:metadata-1-0/AVT/"
        return {"LastChange": f'<Event xmlns="{ns}"><InstanceID val="0">{"".join(v)}</InstanceID></Event>'}

    def changed(self):
        with self.lock:
            subs = list(self.subs.values())
        for s in subs:
            s.poke.set()

    def subscribe(self, service: str, callbacks: str, peer: str, timeout: int) -> "Subscription":
        for url in re.findall(r"<([^<>\s]+)>", callbacks):
            u = urllib.parse.urlsplit(url)
            if u.scheme == "http" and u.hostname == peer:       # never to a third machine (CVE-2020-12695)
                break
        else:
            raise Fault(412, "Precondition Failed")
        s = Subscription(self, service, u, timeout)
        with self.lock:
            if len(self.subs) >= MAX_SUBS:
                raise Fault(503, "Service Unavailable")
            self.subs[s.sid] = s
        return s

    def drop(self, sid: str) -> bool:
        with self.lock:
            s = self.subs.pop(sid, None)
        if s:
            s.gone = True
            s.poke.set()
        return s is not None


class Subscription:
    """One control point that wants to hear of changes. It gets the whole state each time, and only when that has changed."""

    def __init__(self, r: Renderer, service: str, url, timeout: int):
        self.r, self.service, self.url = r, service, url
        self.sid = f"uuid:{uuid.uuid4()}"
        self.until = time.monotonic() + timeout
        self.gone, self.poke = False, threading.Event()

    def start(self):
        self.poke.set()
        threading.Thread(target=self.run, daemon=True).start()

    def run(self):
        seq, last, failed = 0, None, 0
        while not self.gone:
            left = self.until - time.monotonic()
            if left <= 0 or failed >= 3:
                break
            if not self.poke.wait(min(left, 30)):
                continue
            time.sleep(0.1)                             # changes come in bunches
            self.poke.clear()
            now = self.r.variables(self.service)
            if now == last or self.gone:
                continue
            try:
                self.send(seq, now)
                last, failed = now, 0
            except (OSError, http.client.HTTPException):
                failed += 1
            seq = seq % 4294967295 + 1
        self.r.drop(self.sid)

    def send(self, seq: int, values: dict):
        body = ('<?xml version="1.0" encoding="utf-8"?>\n<e:propertyset xmlns:e="urn:schemas-upnp-org:event-1-0">'
                + "".join(f"<e:property><{k}>{escape(v)}</{k}></e:property>" for k, v in values.items()) + "</e:propertyset>").encode()
        c = http.client.HTTPConnection(self.url.hostname, self.url.port or 80, timeout=5)
        try:
            c.request("NOTIFY", (self.url.path or "/") + (f"?{self.url.query}" if self.url.query else ""), body, {
                "CONTENT-TYPE": 'text/xml; charset="utf-8"', "NT": "upnp:event", "NTS": "upnp:propchange", "SID": self.sid, "SEQ": str(seq)})
            c.getresponse().read(1024)
        finally:
            c.close()


# ---------------------------------------------------------------------------- HTTP
class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    timeout = 30
    server_version, sys_version = SERVER, ""

    def version_string(self):
        return SERVER

    def log_message(self, *a):
        pass                                            # requests name the music server and its token

    @property
    def r(self) -> Renderer:
        return self.server.renderer

    def reply(self, code: int, body: str = "", **headers):
        data = body.encode()
        self.send_response(code)
        if data:
            self.send_header("Content-Type", 'text/xml; charset="utf-8"')
        for k, v in headers.items():
            self.send_header(k.replace("_", "-"), v)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(data)

    def ours(self) -> bool:
        """The request names this address (a web page with a renamed host does not)."""
        if self.headers.get("Host", "").strip() in (f"{self.r.ip}:{self.r.port}", self.r.ip):
            return True
        self.close_connection = True
        self.reply(400)
        return False

    def do_GET(self):
        if not self.ours():
            return
        path = self.path.split("?")[0].strip("/")
        if path == "device.xml":
            return self.reply(200, self.r.device())
        if path.endswith(".xml") and path[:-4] in SERVICES:
            return self.reply(200, scpd(path[:-4]))
        self.reply(404)

    do_HEAD = do_GET

    def service(self, what: str):
        m = re.fullmatch(rf"/(\w+)/{what}", self.path)
        return m[1] if m and m[1] in SERVICES else None

    def do_POST(self):
        self.close_connection = True                    # until the body has been read
        if not self.ours():
            return
        s, size = self.service("control"), self.headers.get("Content-Length", "")
        if not s:
            return self.reply(404)
        if not size.isdigit() or int(size) > MAX_BODY:
            return self.reply(413)
        body = self.rfile.read(int(size))
        self.close_connection = self.headers.get("Connection", "").lower() == "close"
        m = re.fullmatch(r'"?([^"#]+)#(\w+)"?', self.headers.get("SOAPACTION", "").strip())
        action = m[2] if m and m[1] == kind(s) else ""
        try:
            if action not in SERVICES[s][0]:
                raise Fault(401, "Invalid Action")
            out = self.r.act(s, action, arguments(body, action, SERVICES[s][0][action][0]))
            inner = "".join(f"<{n}>{escape(str(out[n]))}</{n}>" for n, _ in SERVICES[s][0][action][1])
            self.reply(200, ENVELOPE % f'<u:{action}Response xmlns:u="{kind(s)}">{inner}</u:{action}Response>', EXT="")
        except Fault as e:
            self.reply(500, ENVELOPE % ('<s:Fault><faultcode>s:Client</faultcode><faultstring>UPnPError</faultstring><detail><UPnPError '
                                        f'xmlns="urn:schemas-upnp-org:control-1-0"><errorCode>{e.args[0]}</errorCode><errorDescription>'
                                        f"{escape(e.args[1])}</errorDescription></UPnPError></detail></s:Fault>"), EXT="")

    def do_SUBSCRIBE(self):
        if not self.ours():
            return
        s = self.service("event")
        if not s:
            return self.reply(404)
        m = re.fullmatch(r"Second-(\d{1,9})", self.headers.get("TIMEOUT", "").strip(), re.I)
        t = max(60, min(MAX_AGE, int(m[1]))) if m else MAX_AGE
        sid = self.headers.get("SID")
        if sid:
            sub = self.r.subs.get(sid.strip())
            if not sub or sub.service != s:
                return self.reply(412)
            sub.until = time.monotonic() + t
            return self.reply(200, SID=sub.sid, TIMEOUT=f"Second-{t}")
        try:
            sub = self.r.subscribe(s, self.headers.get("CALLBACK", ""), self.client_address[0], t)
        except Fault as e:
            return self.reply(e.args[0])
        self.reply(200, SID=sub.sid, TIMEOUT=f"Second-{t}")
        self.wfile.flush()
        sub.start()                                     # the first event comes after the answer that names it

    def do_UNSUBSCRIBE(self):
        if self.ours():
            self.reply(200 if self.r.drop(self.headers.get("SID", "").strip()) else 412)


ENVELOPE = ('<?xml version="1.0" encoding="utf-8"?>\n<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" '
            's:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body>%s</s:Body></s:Envelope>')


def arguments(body: bytes, action: str, wanted) -> dict:
    if b"<!DOCTYPE" in body or b"<!ENTITY" in body:
        raise Fault(402, "Invalid args")
    try:
        call = next(e for e in ET.fromstring(body).iter() if e.tag.rsplit("}", 1)[-1] == action)
    except (ET.ParseError, StopIteration, LookupError, ValueError):
        raise Fault(402, "Invalid args") from None
    got = {e.tag.rsplit("}", 1)[-1]: "".join(e.itertext()) for e in call}
    # the metadata, the speed and the ids may be left out: some apps do
    if any(n not in got for n, _ in wanted if n not in ("InstanceID", "Channel", "Speed", "CurrentURIMetaData", "NextURIMetaData", "ConnectionID")):
        raise Fault(402, "Invalid args")
    return got


class HTTP(http.server.ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(self, renderer: Renderer):
        self.renderer = renderer
        self.calls = threading.BoundedSemaphore(MAX_CALLS)
        super().__init__((renderer.ip, renderer.port), Handler)
        renderer.port = self.server_port

    def process_request(self, request, client_address):
        if not self.calls.acquire(blocking=False):
            return self.shutdown_request(request)
        super().process_request(request, client_address)

    def process_request_thread(self, request, client_address):
        try:
            super().process_request_thread(request, client_address)
        finally:
            self.calls.release()

    def handle_error(self, request, client_address):
        pass                                            # a caller that went away


# ---------------------------------------------------------------------------- SSDP
class SSDP(threading.Thread):
    """Being found: answers searches and says hello, on the one interface that has `ip`."""

    def __init__(self, renderer: Renderer, group: str = GROUP, port: int = SSDP_PORT):
        super().__init__(daemon=True)
        self.r, self.to = renderer, (group, port)
        self.stopped = threading.Event()
        me = socket.inet_aton(renderer.ip)
        self.rx = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.rx.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self.rx.bind((group, port))
        self.rx.setsockopt(socket.IPPROTO_IP, socket.IP_ADD_MEMBERSHIP, socket.inet_aton(group) + me)
        self.tx = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.tx.bind((renderer.ip, 0))
        self.tx.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_IF, me)
        self.tx.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_TTL, struct.pack("b", 2))
        self.later: queue.PriorityQueue = queue.PriorityQueue(64)

    def names(self) -> list[tuple[str, str]]:
        """(type searched for, unique name)"""
        types = ["upnp:rootdevice", DEVICE] + [kind(s) for s in SERVICES]
        return [(self.r.udn, self.r.udn)] + [(t, f"{self.r.udn}::{t}") for t in types]

    def location(self):
        return f"http://{self.r.ip}:{self.r.port}/device.xml"

    def say(self, hello: bool):
        for t, usn in self.names():
            more = f"CACHE-CONTROL: max-age={MAX_AGE}\r\nLOCATION: {self.location()}\r\nSERVER: {SERVER}\r\n" if hello else ""
            try:
                self.tx.sendto((f"NOTIFY * HTTP/1.1\r\nHOST: {GROUP}:{SSDP_PORT}\r\n{more}NT: {t}\r\nNTS: ssdp:{'alive' if hello else 'byebye'}\r\n"
                                f"USN: {usn}\r\n\r\n").encode(), self.to)
            except OSError:
                pass                                    # the network is away: the next hello

    def run(self):
        hello = time.monotonic()
        greeted = 0
        while not self.stopped.is_set():
            now = time.monotonic()
            if now >= hello:
                self.say(True)
                greeted += 1
                hello = now + (1 if greeted < 3 else HELLO_S)
            while not self.later.empty() and self.later.queue[0][0] <= now:
                _, _, to, data = self.later.get()
                try:
                    self.tx.sendto(data, to)
                except OSError:
                    pass
            due = min([hello] + [q[0] for q in self.later.queue[:1]])
            if select.select([self.rx], [], [], max(0, min(1, due - time.monotonic())))[0]:
                try:
                    self.asked(*self.rx.recvfrom(4096))
                except OSError:
                    pass

    def asked(self, data: bytes, who):
        lines = data.decode("latin-1").split("\r\n")
        h = {k.strip().upper(): v.strip() for k, _, v in (ln.partition(":") for ln in lines[1:])}
        if not lines[0].startswith("M-SEARCH") or h.get("MAN", "").strip('"') != "ssdp:discover" or not ipaddress.ip_address(who[0]).is_private:
            return
        st = h.get("ST", "")
        found = self.names() if st == "ssdp:all" else [(t, u) for t, u in self.names() if t == st]
        mx = min(1.0, float(h["MX"])) if re.fullmatch(r"\d{1,3}", h.get("MX", "")) else 0.2
        for t, usn in found:
            answer = (f"HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age={MAX_AGE}\r\nEXT:\r\nLOCATION: {self.location()}\r\nSERVER: {SERVER}\r\n"
                      f"ST: {t}\r\nUSN: {usn}\r\n\r\n").encode()
            try:
                self.later.put_nowait((time.monotonic() + random.uniform(0, mx / 2), secrets.randbits(32), who, answer))
            except queue.Full:
                return

    def close(self):
        self.stopped.set()
        self.join(2)
        self.say(False)
        self.rx.close()
        self.tx.close()
