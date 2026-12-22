import json,urllib.request,re,sys
UA_WEB="Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15"
VIS_UA="Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
def req(url,data=None,h={}):
    r=urllib.request.Request(url,data=data,headers=h)
    try:
        with urllib.request.urlopen(r,timeout=30) as f: return f.status,f.read(),dict(f.headers)
    except urllib.error.HTTPError as e: return e.code,e.read(),dict(e.headers)
st,b,_=req("https://www.youtube.com/",h={"User-Agent":UA_WEB,"Accept-Language":"en-US,en;q=0.9"})
vis=re.search(rb'"visitorData":"([^"]+)"',b); vis=vis.group(1).decode() if vis else None
print("visitor",bool(vis))
ids=sys.argv[1:]
if not ids:
    body={"context":{"client":{"clientName":"WEB","clientVersion":"2.20251217.01.00","hl":"en","gl":"US","visitorData":vis}},"query":"Heart Never official music video"}
    st,b,_=req("https://www.youtube.com/youtubei/v1/search?prettyPrint=false",json.dumps(body).encode(),{"Content-Type":"application/json","User-Agent":UA_WEB})
    ids=list(dict.fromkeys(re.findall(rb'"videoId":"([\w-]{11})"',b)))[:3]; ids=[i.decode() for i in ids]
    t=re.findall(rb'"title":\{"runs":\[\{"text":"([^"]+)"',b)[:3]; print(ids,t)
ids.append("jNQXAC9IVRw")
for vid in ids:
  for variant in ["vis","vis_novisitor"]:
    client={"clientName":"VISIONOS","clientVersion":"1.02","deviceMake":"Apple","deviceModel":"RealityDevice17,1","userAgent":VIS_UA,"osName":"visionOS","osVersion":"26.5.23O471","hl":"en","gl":"US"}
    h={"Content-Type":"application/json","X-YouTube-Client-Name":"101","X-YouTube-Client-Version":"1.02","Origin":"https://www.youtube.com","User-Agent":VIS_UA}
    if variant=="vis" and vis: client["visitorData"]=vis; h["X-Goog-Visitor-Id"]=vis
    body={"context":{"client":client},"videoId":vid,"contentCheckOk":True,"racyCheckOk":True,"playbackContext":{"contentPlaybackContext":{"html5Preference":"HTML5_PREF_WANTS"}}}
    st,b,_=req("https://www.youtube.com/youtubei/v1/player?prettyPrint=false",json.dumps(body).encode(),h)
    j=json.loads(b) if st==200 else {}
    ps=j.get("playabilityStatus",{})
    print("==",vid,variant,st,ps.get("status"),ps.get("reason"),j.get("videoDetails",{}).get("title"))
    af=j.get("streamingData",{}).get("adaptiveFormats",[])
    for f in af:
        if "url" not in f: continue
        m=f.get("mimeType","")
        if not (("avc1" in m and f.get("height",0)<=720 and f.get("height",0)>=360) or "mp4a" in m): continue
        u=f["url"]; L=int(f.get("contentLength","0") or 0)
        res=[]
        for a in [0, 5*1024*1024, max(0,L-5*1024*1024)]:
            if a>=L and L: continue
            st2,b2,hh=req(u,h={"User-Agent":VIS_UA,"Range":"bytes=%d-%d"%(a,min(L-1,a+5*1024*1024-1) if L else a+1024)})
            res.append((a,st2,len(b2)))
        print("  ",f.get("itag"),m[:30],f.get("height"),L,"n=" in u,"pot=" in u,res)
