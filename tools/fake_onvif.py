"""SIMULATED ONVIF camera for tests only. Verifies the WS-Security digest; points at a real RTSP server."""
import base64
import hashlib
import re
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

USER, PASSWORD = "admin", "s3cret!"


def envelope(body):
    return ('<?xml version="1.0"?><s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope" '
            'xmlns:tds="http://www.onvif.org/ver10/device/wsdl" xmlns:trt="http://www.onvif.org/ver10/media/wsdl" '
            'xmlns:tt="http://www.onvif.org/ver10/schema" xmlns:tptz="http://www.onvif.org/ver20/ptz/wsdl">'
            f'<s:Body>{body}</s:Body></s:Envelope>').encode()


def profile(token, source, width, height):
    return (f'<trt:Profiles token="{token}"><tt:Name>{token}</tt:Name><tt:VideoSourceConfiguration token="v">'
            f'<tt:SourceToken>{source}</tt:SourceToken></tt:VideoSourceConfiguration><tt:VideoEncoderConfiguration token="e">'
            f'<tt:Encoding>H264</tt:Encoding><tt:Resolution><tt:Width>{width}</tt:Width><tt:Height>{height}</tt:Height></tt:Resolution>'
            '<tt:RateControl><tt:FrameRateLimit>15</tt:FrameRateLimit><tt:BitrateLimit>512</tt:BitrateLimit></tt:RateControl>'
            '</tt:VideoEncoderConfiguration><tt:PTZConfiguration token="p"/></trt:Profiles>')


class Handler(BaseHTTPRequestHandler):
    rtsp_port = 8554
    calls = []

    def log_message(self, *a):
        pass

    def reply(self, code, body):
        self.send_response(code)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def authenticated(self, xml):
        m = re.search(r"<Username>(.*?)</Username>.*?PasswordDigest\">(.*?)</Password>.*?Base64Binary\">(.*?)</Nonce>.*?<Created[^>]*>(.*?)</Created>", xml, re.S)
        if not m:
            return False
        user, digest, nonce, created = m.groups()
        want = base64.b64encode(hashlib.sha1(base64.b64decode(nonce) + created.encode() + PASSWORD.encode()).digest()).decode()
        return user == USER and digest == want

    def do_POST(self):
        xml = self.rfile.read(int(self.headers["Content-Length"])).decode()
        op = re.search(r"<s:Body><\w+:(\w+)", xml).group(1)
        self.calls.append(op)
        base = f"http://10.99.99.99:{self.server.server_port}/onvif"  # wrong IP on purpose (NAT case)
        if op == "GetSystemDateAndTime":
            return self.reply(200, envelope("<tds:GetSystemDateAndTimeResponse/>"))
        if not self.authenticated(xml):
            return self.reply(400, envelope("<s:Fault><s:Code><s:Value>ter:NotAuthorized</s:Value></s:Code></s:Fault>"))
        source = "src2" if ">c2" in xml else "src1"
        bodies = {
            "GetServices": "".join(f"<tds:Service><tds:Namespace>http://www.onvif.org/{n}/wsdl</tds:Namespace>"
                                   f"<tds:XAddr>{base}/{s}</tds:XAddr><tds:Version><tt:Major>2</tt:Major><tt:Minor>6</tt:Minor></tds:Version></tds:Service>"
                                   for n, s in (("ver10/media", "media"), ("ver20/ptz", "ptz"))),
            "GetCapabilities": f"<tt:Media><tt:XAddr>{base}/media</tt:XAddr></tt:Media>",
            "GetDeviceInformation": "<tds:Manufacturer>SimLab</tds:Manufacturer><tds:Model>SIM-NVR</tds:Model><tds:FirmwareVersion>1.0</tds:FirmwareVersion><tds:SerialNumber>SIM1</tds:SerialNumber><tds:HardwareId>H1</tds:HardwareId>",
            "GetScopes": "<tds:Scopes><tt:ScopeItem>onvif://www.onvif.org/type/Network_Video_Storage</tt:ScopeItem></tds:Scopes>",
            "GetProfiles": profile("c1-main", "src1", 1280, 720) + profile("c1-sub", "src1", 320, 240) + profile("c2-main", "src2", 1280, 720),
            "GetStreamUri": f"<trt:MediaUri><tt:Uri>rtsp://10.99.99.99:{self.rtsp_port}/{'ch2' if source == 'src2' else 'ch1sub' if 'c1-sub' in xml else 'ch1'}</tt:Uri></trt:MediaUri>",
            "GetNodes": '<tptz:PTZNode token="n1"><tt:Name>node</tt:Name></tptz:PTZNode>',
            "GetConfigurations": '<tptz:PTZConfiguration token="p"><tt:Name>ptz</tt:Name></tptz:PTZConfiguration>',
            "GetPresets": '<tptz:Preset token="1"><tt:Name>Door</tt:Name></tptz:Preset>',
            "ContinuousMove": "", "Stop": "", "GotoPreset": "",
        }
        if op not in bodies:
            return self.reply(500, envelope("<s:Fault><s:Reason><s:Text>ActionNotSupported</s:Text></s:Reason></s:Fault>"))
        self.reply(200, envelope(f"<tds:{op}Response>{bodies[op]}</tds:{op}Response>"))


def start(rtsp_port):
    Handler.rtsp_port = rtsp_port
    httpd = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=httpd.serve_forever, daemon=True).start()
    return httpd
