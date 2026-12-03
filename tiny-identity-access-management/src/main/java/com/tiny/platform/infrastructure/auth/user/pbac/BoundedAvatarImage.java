package com.tiny.platform.infrastructure.auth.user.pbac;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.*;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** CPU work occurs before authority transactions; explicit input/pixel/output and concurrency budgets. */
final class BoundedAvatarImage {
    private static final Semaphore CAPACITY=new Semaphore(2,true);
    record Image(byte[] bytes,String sha256){Image{bytes=bytes.clone();}@Override public byte[] bytes(){return bytes.clone();}}
    static Image normalize(byte[] source,String declaredType){
        Objects.requireNonNull(source);Objects.requireNonNull(declaredType);
        if(source.length<1||source.length>1048576||!Set.of("image/png","image/jpeg","image/gif","image/webp").contains(declaredType))throw new IllegalArgumentException("Bounded supported image input required");
        if(!CAPACITY.tryAcquire())throw new IllegalStateException("Avatar transformation capacity exhausted");
        try(var stream=new MemoryCacheImageInputStream(new ByteArrayInputStream(source))){
            var readers=ImageIO.getImageReaders(stream);if(!readers.hasNext())throw new IllegalArgumentException("Registered image decoder required");
            var reader=readers.next();try{
                reader.setInput(stream,true,true);String format=reader.getFormatName().toLowerCase(Locale.ROOT);
                String actual=switch(format){case "png"->"image/png";case "jpeg","jpg"->"image/jpeg";case "gif"->"image/gif";case "webp"->"image/webp";default->throw new IllegalArgumentException("Unsupported registered decoder");};
                if(!actual.equals(declaredType))throw new IllegalArgumentException("Declared image type differs from actual bytes");
                int width=reader.getWidth(0),height=reader.getHeight(0);
                if(width<1||height<1||width>4096||height>4096||Math.multiplyExact((long)width,height)>4000000)throw new IllegalArgumentException("Image pixel budget exceeded");
                var decoded=reader.read(0);if(decoded==null)throw new IllegalArgumentException("Image decode failed");
                var image=new BufferedImage(200,200,BufferedImage.TYPE_INT_ARGB);var graphics=image.createGraphics();
                try{graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);double ratio=Math.min(200.0/width,200.0/height);int w=Math.max(1,(int)Math.round(width*ratio)),h=Math.max(1,(int)Math.round(height*ratio));graphics.drawImage(decoded,(200-w)/2,(200-h)/2,w,h,null);}finally{graphics.dispose();decoded.flush();}
                try{var output=new ByteArrayOutputStream();if(!ImageIO.write(image,"png",output))throw new IllegalStateException("PNG encoder unavailable");byte[] bytes=output.toByteArray();if(bytes.length<1||bytes.length>1048576)throw new IllegalStateException("Encoded avatar budget exceeded");return new Image(bytes,HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));}finally{image.flush();}
            }finally{reader.dispose();}
        }catch(IOException|NoSuchAlgorithmException failure){throw new IllegalArgumentException("Valid bounded image required",failure);}finally{CAPACITY.release();}
    }
}
