import jdk.jfr.consumer.*;
import java.nio.file.*;
import java.util.*;
class State {
 public static void main(String[] args)throws Exception {
  var list=RecordingFile.readAllEvents(Path.of(args[0])).stream()
   .filter(e->e.getEventType().getName().equals("com.atomlib.GlBridgePass")&&"main".equals(e.getString("path"))&&"atomlibstarter".equals(e.getString("host")))
   .sorted(Comparator.comparing(RecordedEvent::getStartTime)).toList();
  int id=list.get(0).getInt("hostIdentity");
  System.out.println(Integer.toHexString(id));
  for(var key:List.of("captureNanos","restoreNanos","captureNativeCalls","restoreNativeCalls","captureTextureUnits")){
   long[] x=list.stream().filter(e->e.getInt("hostIdentity")==id).mapToLong(e->((Number)e.getValue(key)).longValue()).sorted().toArray();
   System.out.printf("%s n=%d sum=%d min=%d p50=%d p95=%d max=%d%n",key,x.length,Arrays.stream(x).sum(),x[0],x[(x.length-1)/2],x[(95*x.length-1)/100],x[x.length-1]);
  }
 }
}
