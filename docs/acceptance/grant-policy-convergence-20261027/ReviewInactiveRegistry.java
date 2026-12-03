import java.nio.file.*;
import com.tiny.platform.accesscontrol.application.pbac.CodeOwnedMetadataCatalog;
class ReviewInactiveRegistry{public static void main(String[]args)throws Exception{var r=CodeOwnedMetadataCatalog.declarations();for(var action:Files.readAllLines(Path.of(args[0])).stream().map(x->x.split("\t")).filter(x->x.length==8).map(x->x[4]).distinct().sorted().toList()){try{var o=r.requireAction(action);System.out.println(action+"\t"+o.resourceType()+"\t"+o.executionPoints());}catch(Exception e){System.out.println(action+"\tMISSING");}}}}
