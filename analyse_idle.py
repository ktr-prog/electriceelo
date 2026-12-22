import sys
from perfetto.trace_processor import TraceProcessor
tp = TraceProcessor(trace=sys.argv[1])
dur = list(tp.query("select (max(ts+dur)-min(ts))/1e9 s from slice"))[0].s or 15
rows = list(tp.query("""select utid, thread.name tname, thread.tid, process.pid, process.name pname from thread join process using(upid)
 where process.name like '%electriceel%'"""))
main = [r for r in rows if r.tid == r.pid]
if not main: print("no app"); sys.exit()
m = main[0].utid
fr = list(tp.query(f"select count(*) n, sum(dur)/1e6 ms from slice s join thread_track t on s.track_id=t.id where t.utid={m} and s.name like 'Choreographer#doFrame%'"))[0]
print(f"window {dur:.1f} s: frames drawn {fr.n} ({fr.n/dur:.1f}/s), their main-thread time {fr.ms or 0:.0f} ms")
run = list(tp.query(f"select sum(dur)/1e6 ms from sched where utid={m}"))[0].ms or 0
print(f"main thread running {run:.0f} ms ({run/dur/10:.1f} %)")
rt = [r for r in rows if r.tname == 'RenderThread']
if rt:
    rr = list(tp.query(f"select sum(dur)/1e6 ms from sched where utid={rt[0].utid}"))[0].ms or 0
    print(f"RenderThread running {rr:.0f} ms ({rr/dur/10:.1f} %)")
print("\n-- main thread slices by total (depth<=1)")
for r in tp.query(f"""select s.name, count(*) n, sum(s.dur)/1e6 ms from slice s join thread_track t on s.track_id=t.id
 where t.utid={m} and s.depth<=1 group by s.name order by ms desc limit 25"""):
    print(f"{r.ms:8.1f} ms  x{r.n:<5} {r.name}")
print("\n-- what invalidates / animates in frames (depth 2-4, by count)")
for r in tp.query(f"""select s.name, count(*) n, sum(s.dur)/1e6 ms from slice s join thread_track t on s.track_id=t.id
 where t.utid={m} and s.depth between 2 and 4 group by s.name order by n desc limit 20"""):
    print(f"x{r.n:<6} {r.ms:8.1f} ms  {r.name}")
print("\n-- app threads running")
for r in tp.query("""select thread.name tname, sum(sched.dur)/1e6 ms, count(*) n from sched join thread using(utid) join process using(upid)
 where process.name like '%electriceel%' group by thread.name order by ms desc limit 20"""):
    print(f"{r.ms:8.1f} ms  x{r.n:<6} {r.tname}")
print("\n-- binder calls from the app (by count)")
try:
    for r in tp.query("""select s.name, count(*) n, sum(s.dur)/1e6 ms from slice s join thread_track t on s.track_id=t.id join thread using(utid) join process using(upid)
     where process.name like '%electriceel%' and s.name like 'binder%' group by s.name order by n desc limit 10"""):
        print(f"x{r.n:<6} {r.ms:8.1f} ms  {r.name}")
except Exception as e:
    print(e)
