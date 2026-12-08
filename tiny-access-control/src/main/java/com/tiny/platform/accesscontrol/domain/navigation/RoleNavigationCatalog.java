package com.tiny.platform.accesscontrol.domain.navigation;

import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract.WorkloadDependency;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Explicit presentation grants; this graph never creates business grants. */
public final class RoleNavigationCatalog {
    public static final int MAX_NODES = 10000;
    public record Requirement(int group, long permissionId, boolean negated, String fixedGrantCondition) {
        public Requirement(int group,long permissionId,boolean negated){this(group,permissionId,negated,null);}
        public Requirement { if (group < 0 || permissionId <= 0 || fixedGrantCondition!=null && (negated || fixedGrantCondition.isBlank() || fixedGrantCondition.length()>65536)) throw new IllegalArgumentException("Invalid requirement"); }
    }
    public record Node(String key, String parentKey, String title, String kind, String path,
                       String actionKey, boolean enabled, List<Requirement> requirements, boolean accountBaseline,
                       String businessIssue, String dependencyRevision, List<Long> ownPermissionIds,
                       List<Long> independentPermissionIds,List<WorkloadDependency> workloadDependencies) {
        public Node(String key,String parentKey,String title,String kind,String path,String actionKey,boolean enabled,List<Requirement> requirements,
                    boolean accountBaseline,String businessIssue,String dependencyRevision,List<Long> ownPermissionIds,List<Long> independentPermissionIds) {
            this(key,parentKey,title,kind,path,actionKey,enabled,requirements,accountBaseline,businessIssue,dependencyRevision,ownPermissionIds,independentPermissionIds,List.of());
        }
        public Node(String key,String parentKey,String title,String kind,String path,String actionKey,boolean enabled,List<Requirement> requirements,boolean accountBaseline,String businessIssue,String dependencyRevision) {
            this(key,parentKey,title,kind,path,actionKey,enabled,requirements,accountBaseline,businessIssue,dependencyRevision,
                requirements.stream().filter(r->!r.negated()).map(Requirement::permissionId).distinct().sorted().toList(),List.of());
        }
        public Node(String key,String parentKey,String title,String kind,String path,String actionKey,boolean enabled,List<Requirement> requirements,boolean accountBaseline) {
            this(key,parentKey,title,kind,path,actionKey,enabled,requirements,accountBaseline,"","");
        }
        public Node(String key,String parentKey,String title,String kind,String path,String actionKey,boolean enabled,List<Requirement> requirements) {
            this(key,parentKey,title,kind,path,actionKey,enabled,requirements,isAccountPage(path,kind,parentKey),"","");
        }
        public Node {
            validateKey(key);
            if (parentKey != null) { validateKey(parentKey); if (key.startsWith("MENU:") && !parentKey.startsWith("MENU:")) throw new IllegalArgumentException("Menu parent must be a menu"); }
            if (!Set.of("DIRECTORY","MENU","TAB","UI_ACTION").contains(kind)) throw new IllegalArgumentException("Invalid carrier kind");
            if (key.startsWith("UI_ACTION:") != (kind.equals("UI_ACTION") || kind.equals("TAB"))) throw new IllegalArgumentException("Carrier namespace mismatch");
            if ((kind.equals("UI_ACTION") || kind.equals("TAB")) && parentKey == null) throw new IllegalArgumentException("Action requires page");
            title=Objects.requireNonNull(title); path=Objects.requireNonNull(path); actionKey=Objects.requireNonNull(actionKey);
            requirements=List.copyOf(requirements);
            businessIssue=Objects.requireNonNull(businessIssue);dependencyRevision=Objects.requireNonNull(dependencyRevision);
            ownPermissionIds=permissionIds(ownPermissionIds);independentPermissionIds=permissionIds(independentPermissionIds);
            workloadDependencies=List.copyOf(workloadDependencies);
            accountBaseline=isAccountPage(path,kind,parentKey);
        }
        private static List<Long> permissionIds(List<Long> values) {
            if(values==null||values.stream().anyMatch(id->id==null||id<=0))throw new IllegalArgumentException("Valid projected business permission IDs required");
            return values.stream().distinct().sorted().toList();
        }
    }
    private final Map<String,Node> nodes;
    public static boolean isAccountPage(String path,String kind,Object parent) {
        return ("/".equals(path) && "MENU".equals(kind) && parent == null)
            || (Set.of("/profile/center","/profile/setting").contains(path) && "MENU".equals(kind))
            || ("/profile".equals(path) && "DIRECTORY".equals(kind));
    }
    public RoleNavigationCatalog(Collection<Node> values) {
        if (values.size()>MAX_NODES) throw new IllegalArgumentException("Navigation catalog budget exceeded");
        var indexed=new TreeMap<String,Node>();
        var excluded=new HashSet<String>();
        for(var node:values) if(node.key().startsWith("MENU:") && (node.path().equals("/exception") || node.path().startsWith("/exception/"))) excluded.add(node.key());
        boolean grew;
        do { grew=false; for(var node:values) if(node.parentKey()!=null && excluded.contains(node.parentKey()) && excluded.add(node.key())) grew=true; } while(grew);
        for(var node:values) if(!excluded.contains(node.key()) && indexed.put(node.key(),node)!=null) throw new IllegalArgumentException("Duplicate carrier");
        for(var node:indexed.values()) {
            var parent = node.parentKey() == null ? null : indexed.get(node.parentKey());
            if (parent != null && parent.kind().equals("UI_ACTION")) throw new IllegalArgumentException("Buttons cannot contain navigation children");
            if (node.kind().equals("TAB") && parent != null) {
                if (!Set.of("MENU", "TAB").contains(parent.kind())) throw new IllegalArgumentException("Tab requires page or tab parent");
                if (!node.path().equals(parent.path())) throw new IllegalArgumentException("Tab must remain on its parent page");
            }
            var seen=new HashSet<String>(); var cursor=node;
            while(cursor!=null) {
                if(!seen.add(cursor.key())) throw new IllegalArgumentException("Navigation cycle");
                if(cursor.parentKey()==null) break;
                cursor=indexed.get(cursor.parentKey());
                if(cursor==null) throw new IllegalArgumentException("Missing or cross-scope parent");
            }
        }
        nodes=Collections.unmodifiableMap(indexed);
    }
    public List<Node> nodes() { return List.copyOf(nodes.values()); }
    public void validateSelection(Set<String> selected) {
        if(selected.size()>MAX_NODES) throw new IllegalArgumentException("Selection budget exceeded");
        for(String key:selected) {
            var node=nodes.get(key);
            if(node==null || !node.enabled()) throw new IllegalArgumentException("Unavailable role carrier: "+key);
            if(node.parentKey()!=null && !selected.contains(node.parentKey())) throw new IllegalArgumentException("Missing selected parent: "+node.parentKey());
        }
    }
    public Set<String> applyDelta(Set<String> before, Set<String> add, Set<String> remove) {
        if(!Collections.disjoint(add,remove)) throw new IllegalArgumentException("Overlapping navigation delta");
        var result=new TreeSet<>(before); result.removeAll(remove); result.addAll(add);
        for(String key:remove) validateKey(key);
        validateSelection(result); return Collections.unmodifiableSet(result);
    }
    public String revision() {
        try {
            var digest=MessageDigest.getInstance("SHA-256");
            for(var n:nodes.values()) {
                for(String value:List.of(n.key(),Objects.toString(n.parentKey(),""),n.title(),n.kind(),n.path(),n.actionKey(),Boolean.toString(n.enabled()),n.businessIssue(),n.dependencyRevision())) {
                    byte[] b=value.getBytes(StandardCharsets.UTF_8); digest.update((b.length+":").getBytes(StandardCharsets.UTF_8));digest.update(b);
                }
                n.requirements().stream().sorted(Comparator.comparingInt(Requirement::group).thenComparingLong(Requirement::permissionId).thenComparing(Requirement::negated))
                    .forEach(r->digest.update(("R:"+r.group()+":"+r.permissionId()+":"+r.negated()+":"+Objects.toString(r.fixedGrantCondition(),"")+";").getBytes(StandardCharsets.UTF_8)));
                digest.update(("OWN:"+n.ownPermissionIds()+";INDEPENDENT:"+n.independentPermissionIds()+";").getBytes(StandardCharsets.UTF_8));
                digest.update((byte)0);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch(java.security.NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }
    public static void validateKey(String key) {
        if(key==null || !key.matches("(?:MENU|UI_ACTION):[1-9][0-9]{0,18}")) throw new IllegalArgumentException("Invalid carrier key");
        try { Long.parseLong(key.substring(key.indexOf(':')+1)); } catch(NumberFormatException ex) { throw new IllegalArgumentException("Invalid carrier id",ex); }
    }
}
