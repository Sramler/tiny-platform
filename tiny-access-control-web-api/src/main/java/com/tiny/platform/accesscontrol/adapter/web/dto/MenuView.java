package com.tiny.platform.accesscontrol.adapter.web.dto;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Objects;

/** Menu namespace only; this response never joins a button or endpoint by the same numeric ID. */
public record MenuView(long id,Long tenantId,String resourceLevel,String name,String title,String url,String icon,
        boolean showIcon,int sort,String component,String redirect,boolean hidden,boolean keepAlive,int type,Long parentId,
        boolean enabled,Long createdBy,boolean leaf,List<MenuView> children,ProjectionKind projectionKind,String presentation,
        @JsonInclude(JsonInclude.Include.NON_NULL) FunctionModule functionModule,
        @JsonInclude(JsonInclude.Include.NON_NULL) PageLink contentPage,
        @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean reusableContent,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<PageLink> referencedBy) {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PageLink(Long id, String title, String url) {
        public static PageLink to(MenuView page) { return new PageLink(page.id(), page.title(), page.url()); }
        public static PageLink unavailable() { return new PageLink(null, null, null); }
    }
    public record FunctionModule(String code, String name, boolean reference) {}
    public MenuView(long id,Long tenantId,String resourceLevel,String name,String title,String url,String icon,
            boolean showIcon,int sort,String component,String redirect,boolean hidden,boolean keepAlive,int type,Long parentId,
            boolean enabled,Long createdBy,boolean leaf,List<MenuView> children,ProjectionKind projectionKind,String presentation,
            FunctionModule functionModule) {
        this(id,tenantId,resourceLevel,name,title,url,icon,showIcon,sort,component,redirect,hidden,keepAlive,type,parentId,
            enabled,createdBy,leaf,children,projectionKind,presentation,functionModule,null,false,null);
    }
    public MenuView(long id,Long tenantId,String resourceLevel,String name,String title,String url,String icon,
            boolean showIcon,int sort,String component,String redirect,boolean hidden,boolean keepAlive,int type,Long parentId,
            boolean enabled,Long createdBy,boolean leaf,List<MenuView> children,ProjectionKind projectionKind,String presentation) {
        this(id,tenantId,resourceLevel,name,title,url,icon,showIcon,sort,component,redirect,hidden,keepAlive,type,parentId,
            enabled,createdBy,leaf,children,projectionKind,presentation,null,null,false,null);
    }
    public MenuView(long id,Long tenantId,String resourceLevel,String name,String title,String url,String icon,boolean showIcon,int sort,String component,String redirect,boolean hidden,boolean keepAlive,int type,Long parentId,boolean enabled,Long createdBy,boolean leaf,List<MenuView> children,ProjectionKind projectionKind) { this(id,tenantId,resourceLevel,name,title,url,icon,showIcon,sort,component,redirect,hidden,keepAlive,type,parentId,enabled,createdBy,leaf,children,projectionKind,"PAGE"); }
    public enum ProjectionKind { MENU, STRUCTURAL_ANCESTOR }
    public MenuView {
        presentation=Objects.requireNonNullElse(presentation,"PAGE");
        Objects.requireNonNull(projectionKind,"Server projection kind required");
        children=children==null?List.of():List.copyOf(children);
        if (type!=1 || projectionKind!=ProjectionKind.MENU) {
            functionModule=null; contentPage=null; reusableContent=false; referencedBy=null;
        } else if (referencedBy!=null) referencedBy=List.copyOf(referencedBy);
    }
    public MenuView withChildren(List<MenuView> values){
        return new MenuView(id,tenantId,resourceLevel,name,title,url,icon,showIcon,sort,component,redirect,hidden,keepAlive,
            type,parentId,enabled,createdBy,values.isEmpty(),values,projectionKind,presentation,functionModule,contentPage,reusableContent,referencedBy);
    }
    public MenuView withFunctionModule(FunctionModule module){
        return new MenuView(id,tenantId,resourceLevel,name,title,url,icon,showIcon,sort,component,redirect,hidden,keepAlive,
            type,parentId,enabled,createdBy,leaf,children,projectionKind,presentation,module,contentPage,reusableContent,referencedBy);
    }
    public MenuView withPageContent(PageLink source, boolean reusable, List<PageLink> incoming) {
        return new MenuView(id,tenantId,resourceLevel,name,title,url,icon,showIcon,sort,component,redirect,hidden,keepAlive,
            type,parentId,enabled,createdBy,leaf,children,projectionKind,presentation,functionModule,source,reusable,incoming);
    }
}
