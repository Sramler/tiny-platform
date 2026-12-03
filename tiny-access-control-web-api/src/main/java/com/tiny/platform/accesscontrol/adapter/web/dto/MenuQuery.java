package com.tiny.platform.accesscontrol.adapter.web.dto;
public record MenuQuery(String name,String title,String url,Long parentId,Boolean enabled,Integer limit,Integer offset) {
    public MenuQuery {
        if(parentId!=null&&parentId<=0||limit!=null&&(limit<1||limit>200)||offset!=null&&(offset<0||offset>10000))throw new IllegalArgumentException("Bounded menu query required");
        for(String text:new String[]{name,title,url})if(text!=null&&(text.length()>200||text.codePoints().anyMatch(Character::isISOControl)))throw new IllegalArgumentException("Invalid menu query");
    }
}
