import http.server,json,math,ssl,struct,sys,time
busy=[0]
class H(http.server.BaseHTTPRequestHandler):
    protocol_version="HTTP/1.1"
    def log_message(s,*a): pass
    def do_GET(s):
        b=json.dumps([{"id":"nyx-cute","saved":True,"description":"soft and lively","metadata":{"title":"Cute","gain_db":"7"}},{"id":"v_1","saved":False}]).encode()
        s.send_response(200); s.send_header("Content-Length",str(len(b))); s.end_headers(); s.wfile.write(b)
    def do_POST(s):
        q=s.rfile.read(int(s.headers["Content-Length"])).decode(); v=q.split('name="voice_id"\r\n\r\n')[1].split("\r\n")[0]; s.close_connection=True
        t=q.split('name="text"\r\n\r\n')[1].split("\r\n")[0]; open(sys.argv[4],"a").write(v+"\t"+t+"\n")
        if v=="always-busy" or v=="busy" and busy[0]<3:
            busy[0]+=1; s.send_response(409); s.send_header("Content-Length","0"); s.end_headers(); return
        if v=="gone": s.send_response(404); s.send_header("Content-Length","0"); s.end_headers(); return
        if v=="hang": time.sleep(6); return
        s.send_response(200); s.send_header("Transfer-Encoding","chunked"); s.end_headers()
        d=b"" if v=="empty" else struct.pack("<24000h",*[int(16384*math.sin(2*math.pi*300*i/24000)) for i in range(24000)])
        try:
            for i in range(0,len(d),9601):                             # an odd number: a sample is split between two pieces
                p=d[i:i+9601]; s.wfile.write(b"%x\r\n"%len(p)+p+b"\r\n"); s.wfile.flush()
                if v=="cut" and i: s.connection.close(); return
                if v=="slow": time.sleep(.3)
            s.wfile.write(b"0\r\n\r\n")
        except OSError: pass
h=http.server.ThreadingHTTPServer((sys.argv[5] if len(sys.argv)>5 else "127.0.0.1",int(sys.argv[1])),H); c=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); c.load_cert_chain(sys.argv[2],sys.argv[3]); h.socket=c.wrap_socket(h.socket,server_side=True); h.serve_forever()
