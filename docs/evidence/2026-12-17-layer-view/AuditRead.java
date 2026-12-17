import java.nio.file.*;
import jdk.jfr.consumer.*;
import java.util.*;
public class AuditRead {
 public static void main(String[] args)throws Exception{
  var rows=new TreeMap<java.time.Instant,String>();
  try(var r=new RecordingFile(Path.of(args[0]))){
   while(r.hasMoreEvents()){
    var e=r.readEvent();
    if(e.getEventType().getName().equals("com.atomlib.PagePhase"))
     rows.put(e.getStartTime(),e.getString("phase")+","+e.getDuration().toNanos()+","+e.getLong("borrowNanos")+","+e.getString("page")+","+e.getInt("regionCalls")+","+e.getBoolean("success")+","+e.getLong("rasterNanos")+","+e.getLong("cacheNanos"));
   }
  }
  rows.values().forEach(System.out::println);
 }
}
