#!/usr/bin/env python3
"""Loads this agent's plugins again without restarting Hermes (the other Nyxes carry on). Run with Hermes's own Python."""
import os, sys
H = os.path.expanduser('~/.hermes'); sys.path.insert(0, H + '/hermes-agent')
from pathlib import Path
from gateway.control_socket import query_gateway_control
r = query_gateway_control(Path(H), 'reload-plugins', params={'home': H + '/profiles/nyx-phone'}, timeout=60) or {}
print({k: r.get(k) for k in ('reloaded', 'error', 'plugins')})
