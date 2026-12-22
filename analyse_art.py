import sys
from perfetto.trace_processor import TraceProcessor
tp = TraceProcessor(trace=sys.argv[1])
print("== threads"); 
for r in tp.query("select utid, name from thread limit 30"): print(r.utid, r.name)
print("== slices by count (all threads), app and library methods")
for r in tp.query("""select s.name, count(*) n, sum(s.dur)/1e6 ms, t.name tn from slice s join thread_track tt on s.track_id=tt.id join thread t using(utid)
 group by s.name, t.name order by n desc limit 80"""):
    print(f"x{r.n:<6} {r.ms:9.1f} ms  [{r.tn}] {r.name}")
print("== children of Choreographer doCallbacks / CallbackRecord.run")
for r in tp.query("""select c.name, count(*) n from slice p join slice c on c.parent_id=p.id
 where p.name like '%CallbackRecord.run%' or p.name like '%Choreographer.doCallbacks%' group by c.name order by n desc limit 30"""):
    print(f"x{r.n:<6} {r.name}")

print("== under ValueAnimator.animateValue / doAnimationFrame (2 levels), all")
for r in tp.query("""select c.name, count(*) n from slice p join slice c on c.parent_id=p.id
 where p.name like 'android.animation.ValueAnimator.animateValue%' or p.name like 'android.animation.ValueAnimator.doAnimationFrame%'
 or p.name like 'android.animation.AnimationHandler.doAnimationFrame%' group by c.name order by n desc limit 40"""):
    print(f"x{r.n:<6} {r.name}")
print("== any app/leanback/exo method on main with count >= 50")
for r in tp.query("""select s.name, count(*) n from slice s join thread_track tt on s.track_id=tt.id join thread t using(utid)
 where t.name='main' and (s.name like 'com.liskovsoft%' or s.name like 'androidx.leanback%' or s.name like 'com.google%' or s.name like 'androidx.%')
 group by s.name order by n desc limit 40"""):
    print(f"x{r.n:<6} {r.name}")
