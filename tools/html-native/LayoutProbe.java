import com.google.gson.Gson;
import com.google.gson.Strictness;
import com.google.gson.GsonBuilder;
import framefolio.core.model.Rect;
import framefolio.ui.layout.AlbumLayout;
import framefolio.ui.layout.UiNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

// Only style constraints enter this process. No reference coordinates or browser.
public class LayoutProbe {
    record Sheet(int viewportHeight, double[] dockParts, double max, double margin, double dx, double dy,
                 double height, double[][] items) {
        void solve(Map<String,Rect> boxes) {
            if (items.length != 5 || max <= 0 || height <= 0 || margin < 0 || dx < 0 || dy < 0)
                throw new IllegalArgumentException("Invalid sheet rules");
            var stage = boxes.get("stage");
            double w = Math.min(max,stage.width());
            double total = height*items.length;
            var card = new Rect(stage.x()+(stage.width()-w)/2,stage.y()+margin,w,total+2*dy);
            boxes.put("card",card);
            var nodes = new ArrayList<UiNode>();
            for (int i=0;i<items.length;i++) nodes.add(UiNode.leaf("row"+i,0,height,0));
            var rows = AlbumLayout.column(AlbumLayout.inset(card,dx,dy),0,nodes);
            for (int i=0;i<items.length;i++) {
                var row = rows.get("row"+i);
                var item = items[i];
                if (item.length!=3 || item[0]<=0 || item[1]<=0 || item[2]<0 || item[1]+item[2]>height)
                    throw new IllegalArgumentException("Invalid control size");
                boxes.put("row"+i,row);
                // Remaining space belongs to the label. Center the control above the bottom rule.
                var area = new Rect(row.x(),row.y()+(height-item[2]-item[1])/2,row.width(),item[1]);
                var line = AlbumLayout.row(area,0,UiNode.leaf("label",0,0,1),
                        UiNode.leaf("control",item[0],0,0));
                boxes.put("control"+i,line.get("control"));
            }
        }
    }
    public static void main(String[] args) throws Exception {
        Gson gson = new GsonBuilder().setStrictness(Strictness.STRICT).setPrettyPrinting().create();
        var root = gson.fromJson(Files.readString(Path.of(args[0])),com.google.gson.JsonObject.class);
        var results = new TreeMap<String,Map<String,Rect>>();
        for (String width : root.keySet()) {
            var css = gson.fromJson(root.get(width),Sheet.class);
            int w = Integer.parseInt(width);
            if (w<1 || css.viewportHeight<1) throw new IllegalArgumentException("Invalid viewport");
            for (String page: List.of("gallery","maker","templates","settings")) {
                var boxes = new TreeMap<>(AlbumLayout.create(w,css.viewportHeight,page,false).boxes());
                if (page.equals("settings")) css.solve(boxes);
                if (page.equals("maker")) {
                    if (css.dockParts.length != 8 || Arrays.stream(css.dockParts).anyMatch(x -> x<0 || !Double.isFinite(x)))
                        throw new IllegalArgumentException("Invalid dock rules");
                    double h = Arrays.stream(css.dockParts).sum();
                    var stack = AlbumLayout.column(boxes.get("album"),0,List.of(
                            UiNode.leaf("rest",0,0,1),UiNode.leaf("derivedDock",0,h,0)));
                    boxes.put("derivedDock",stack.get("derivedDock"));
                }
                results.put(width+":"+page,boxes);
            }
        }
        Files.writeString(Path.of(args[1]),gson.toJson(results)+"\n");
    }
}
