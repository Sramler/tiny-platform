import com.sun.source.tree.*;
import com.sun.source.util.*;
import javax.tools.*;
import javax.lang.model.element.Modifier;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.io.*;

/** Read-only syntax index. No source attribution, class loading, business inference or database writes. */
public class IndexContractFields {
 static final Pattern NAME=Pattern.compile(".*(?:DTO|Dto|Command|Commands|Request|Requests|Response|Responses)$");
 static String esc(Object x){return String.valueOf(x).replace('\t',' ').replace('\n',' ').replace('\r',' ');}
 public static void main(String[] args)throws Exception{
  Path root=Path.of(args[0]).toAbsolutePath(),out=Path.of(args[1]);
  List<Path> paths;
  try(var walk=Files.walk(root)){paths=walk.filter(p->p.toString().endsWith(".java")).filter(p->p.toString().contains("/src/main/java/")).filter(p->!p.toString().contains("/target/")).sorted().toList();}
  var diagnostics=new DiagnosticCollector<JavaFileObject>();var compiler=ToolProvider.getSystemJavaCompiler();
  try(var fm=compiler.getStandardFileManager(diagnostics,null,null);var fields=Files.newBufferedWriter(out.resolve("contract-fields.tsv"));var types=Files.newBufferedWriter(out.resolve("contract-types.tsv"));var errors=Files.newBufferedWriter(out.resolve("contract-parse-errors.tsv"))){
   fields.write("path\ttype_path\tfield\tjava_type\tline\tdeclaration\tselection_basis\tverification\n");
   types.write("path\ttype_path\tline\tkind\tselection_basis\tfield_count\n");
   errors.write("path\tline\tkind\tmessage\n");
   var task=(JavacTask)compiler.getTask(null,fm,diagnostics,List.of("-proc:none"),null,fm.getJavaFileObjectsFromPaths(paths));
   var parsed=task.parse();var trees=Trees.instance(task);long[] counts={0,0,0};
   for(var unit:parsed){counts[0]++;String path=root.relativize(Path.of(unit.getSourceFile().toUri())).toString();boolean fileBasis=path.contains("/dto/")||NAME.matcher(Path.of(path).getFileName().toString().replace(".java","")).matches();
    new TreePathScanner<Void,Boolean>(){
     final Deque<String> names=new ArrayDeque<>();
     @Override public Void visitClass(ClassTree c,Boolean inherited){
      names.addLast(c.getSimpleName().toString());boolean selected=fileBasis||Boolean.TRUE.equals(inherited)||NAME.matcher(c.getSimpleName().toString()).matches();
      String basis=fileBasis?"contract-file-or-dto-package":Boolean.TRUE.equals(inherited)?"nested-contract-type":"contract-type-name";
      if(selected){counts[1]++;int n=0;String type=String.join(".",names);try{
       for(var member:c.getMembers())if(member instanceof VariableTree v&&!v.getModifiers().getFlags().contains(Modifier.STATIC)&&c.getKind()!=Tree.Kind.ENUM&&c.getKind()!=Tree.Kind.INTERFACE&&c.getKind()!=Tree.Kind.ANNOTATION_TYPE){
        long pos=trees.getSourcePositions().getStartPosition(unit,v);long line=unit.getLineMap().getLineNumber(pos);
        String decl=c.getKind()==Tree.Kind.RECORD?"record-component-or-instance-field":"instance-field";
        fields.write(String.join("\t",path,esc(type),esc(v.getName()),esc(v.getType()),Long.toString(line),decl,basis,"STATIC_CANDIDATE_NOT_BUSINESS_FIELD_CONFIRMED")+"\n");n++;counts[2]++;
       }
       long pos=trees.getSourcePositions().getStartPosition(unit,c);
       types.write(String.join("\t",path,esc(type),Long.toString(unit.getLineMap().getLineNumber(pos)),c.getKind().name(),basis,Integer.toString(n))+"\n");
      }catch(IOException ex){throw new UncheckedIOException(ex);}}
      super.visitClass(c,selected);names.removeLast();return null;
     }
    }.scan(unit,false);
   }
   long errorCount=0;for(var d:diagnostics.getDiagnostics())if(d.getKind()==Diagnostic.Kind.ERROR){errorCount++;errors.write(esc(d.getSource()==null?"":d.getSource().getName())+"\t"+d.getLineNumber()+"\t"+d.getKind()+"\t"+esc(d.getMessage(Locale.ROOT))+"\n");}
   Files.writeString(out.resolve("contract-field-index-summary.json"),"{\"scan\":\"all src/main/java Java sources excluding target\",\"parser\":\"JDK javac syntax tree; parse only\",\"sourceFiles\":"+counts[0]+",\"selectedTypes\":"+counts[1]+",\"instanceFieldsAndRecordComponents\":"+counts[2]+",\"parseErrors\":"+errorCount+",\"includesInheritedFields\":false,\"resolvesJsonNames\":false,\"businessFieldCoverageConfirmed\":false}\n");
   System.out.println("files="+counts[0]+" types="+counts[1]+" fields="+counts[2]+" parseErrors="+errorCount);
  }
 }
}
