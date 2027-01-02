package com.bcam.app.nativeverify;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Bundle;
import android.util.Log;

/** Isolated test APK: no product classes, libraries or third-party runner. */
public final class NativeProbe extends Instrumentation {
    private Bundle args;
    private static final String TARGET="com.bcam.app";
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments); args=arguments; start();
    }
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    @Override public void onStart(){
        Bundle result=new Bundle();
        try {
            Context target=getTargetContext();
            check(TARGET.equals(target.getPackageName()),"target package");
            check(!target.getPackageName().equals(getContext().getPackageName()),"separate probe");
            check(!target.getApplicationInfo().sourceDir.equals(getContext().getApplicationInfo().sourceDir),"separate APKs");
            check((target.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE)==0,"minified nondebuggable target");
            PackageInfo info=target.getPackageManager().getPackageInfo(TARGET,0);
            check(info.versionName.equals(args.getString("expectedVersionName")),"target version name");
            check(Long.toString(info.getLongVersionCode()).equals(args.getString("expectedVersionCode")),"target version code");
            ClassLoader loader=target.getClassLoader();
            Class<?> bridge=Class.forName(TARGET+".NativeApp",true,loader);
            check(bridge.getClassLoader()==loader,"target classloader");
            check(bridge.getField("AVAILABLE").getBoolean(null),"actual native library unavailable");
            verify(bridge);
            // The new updater depends on regular NetworkCore. Exercise the actual
            // target classloader's native planner rather than a Kotlin fallback.
            Class<?> core=Class.forName("dev.n2k02.networkcore.RustCore",true,loader);
            check(core.getClassLoader()==loader,"NetworkCore target classloader");
            Object singleton=core.getField("INSTANCE").get(null);
            check(Boolean.TRUE.equals(core.getMethod("getAvailable").invoke(singleton)),"NetworkCore native unavailable");
            long[] plan=(long[])core.getMethod("plan",long.class,int.class,long.class).invoke(null,11L,3,1L);
            check(java.util.Arrays.equals(plan,new long[]{0L,4L,4L,8L,8L,11L}),"NetworkCore actual native range planner");
            Log.i("N2K02-NativeSmoke","Verified transitive NetworkCore native planner");
            // Actual new updater JNI from the minified target APK, never the fixture.
            Class<?> scanner=Class.forName("dev.n2k02.updater.NativeMetadataScanner",true,loader);
            check(scanner.getClassLoader()==loader,"Updater target classloader");
            java.lang.reflect.Method scan=scanner.getDeclaredMethod("nativeScan",String.class,int.class,java.nio.ByteBuffer.class);
            scan.setAccessible(true);
            java.nio.ByteBuffer offsets=java.nio.ByteBuffer.allocateDirect(800).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            check(((Integer)scan.invoke(null,"{}",0,offsets))==0,"Rust updater object scan");
            String feed="[{},1,{\"x\":2}]";
            check(((Integer)scan.invoke(null,feed,1,offsets))==2
                && offsets.getInt(0)==1 && offsets.getInt(4)==3
                && feed.substring(offsets.getInt(8),offsets.getInt(12)).equals("{\"x\":2}"),
                "Rust updater array offsets");
            check(((Integer)scan.invoke(null,"[{}",1,offsets))==-1,"Rust updater malformed scan");
            Log.i("N2K02-NativeSmoke","Verified transitive Updater native metadata object/array/rejection");
            Log.i("N2K02-NativeSmoke","Native kernel loaded and validated");
            result.putString("stream","\nNATIVE_ASSERTIONS_PASSED\n");
            finish(Activity.RESULT_OK,result);
        } catch(Throwable failure){
            Log.e("N2K02-NativeSmoke","Native smoke failed",failure);
            result.putString("stream",Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED,result);
        }
    }
    private static void verify(Class<?> bridge) throws Exception {
        java.lang.reflect.Method facets=bridge.getMethod("rankFacets",int[].class,int[].class,int.class,int.class,int[].class);
        int[] facetResult=new int[6];
        check(((Integer)facets.invoke(null,new int[]{0,0,1,1},new int[]{3,1,0},3,-1,facetResult))==2 &&
            facetResult[0]==1 && facetResult[1]==0,"video facets native aggregation");
        java.lang.reflect.Method moments=bridge.getMethod("sampleTimes",long.class);
        check(java.util.Arrays.equals((long[])moments.invoke(null,8000L),new long[]{500000L,1500000L,2500000L,3500000L,4500000L,5500000L,6500000L,7500000L}),"native frame schedule");
        check(moments.invoke(null,Long.MAX_VALUE)==null,"corrupted metadata cannot wrap time");
        int[] pixels = new int[102400];
        for (int i=0;i<pixels.length;i++) pixels[i]=i*0xff12a5ab;
        java.nio.ByteBuffer out = java.nio.ByteBuffer.allocateDirect(307200);
        long sum=0;
        for(int i=0;i<pixels.length;i+=16) {
            int p=pixels[i]; sum+=(299*((p>>16)&255)+587*((p>>8)&255)+114*(p&255))/1000;
        }
        java.lang.reflect.Method method=bridge.getMethod("packRgb",int[].class,java.nio.ByteBuffer.class);
        check(((Integer) method.invoke(null,pixels,out))==(int)(sum/6400),"brightness");
        for(int p:pixels){check(out.get()==(byte)(p>>16)&&out.get()==(byte)(p>>8)&&out.get()==(byte)p,"RGB tensor");}
        check(((Integer) method.invoke(null,new int[1],out))==-1,"malformed pixels");
        java.lang.reflect.Method direct=bridge.getMethod("packBitmap",Object.class,java.nio.ByteBuffer.class);
        android.graphics.Bitmap bitmap=android.graphics.Bitmap.createBitmap(320,320,android.graphics.Bitmap.Config.ARGB_8888);
        try {
            for(int i=0;i<pixels.length;i++)pixels[i]|=0xff000000;
            bitmap.setPixels(pixels,0,320,0,0,320,320);
            int[] expectedPixels=new int[102400];bitmap.getPixels(expectedPixels,0,320,0,0,320,320);
            java.nio.ByteBuffer expected=java.nio.ByteBuffer.allocateDirect(307200);out.rewind();
            int fallback=(Integer)method.invoke(null,expectedPixels,expected);
            check(((Integer)direct.invoke(null,bitmap,out))==fallback,"direct Bitmap brightness");
            check(expected.equals(out),"direct Bitmap RGB parity");
            bitmap.setPixel(0,0,0x80ff0000);
            check(((Integer)direct.invoke(null,bitmap,out))==-1,"translucent bitmap uses original fallback");
            check(((Integer)direct.invoke(null,bitmap,java.nio.ByteBuffer.allocateDirect(1)))==-1,"short tensor rejected");
        } finally {bitmap.recycle();}
        java.lang.reflect.Method filter=bridge.getMethod("filterDetections",float[].class,float[].class,float.class,int.class,int[].class);
        int[] indices=new int[4];
        int count=(Integer)filter.invoke(null,new float[]{0f,Float.NaN,2.5f,3f},new float[]{.8f,.9f,.9f,.7f},4f,90,indices);
        check(count==2&&indices[0]==0&&indices[1]==3,"Native model-output sanitation");
        java.lang.reflect.Method plan=bridge.getMethod("recordPlan",long.class,long.class,int.class,boolean.class,boolean.class,int.class);
        check(((Integer)plan.invoke(null,299000000L,8000000L,1,true,false,6))==9,"recording storage precedence");
        check(((Integer)plan.invoke(null,900000000L,8000000L,80,true,false,0))==0,"recording normal");
        check(((Long)bridge.getMethod("recordRemaining",long.class,int.class,long.class).invoke(null,10L,1,60010L))==0,"recording deadline");
        check(((Long)bridge.getMethod("recordSegment",long.class,int.class).invoke(null,Long.MAX_VALUE,Integer.MAX_VALUE))==3900000000L,"recording segment bound");
        check(((Long)bridge.getMethod("recordStorage",long.class,long.class).invoke(null,900000000L,8000000L))==600000L,"recording storage estimate");
        check(((Integer)bridge.getMethod("recordBitrate",int.class,int.class,int.class,int.class,boolean.class).invoke(null,1920,1080,30,1,true))==4976640,"encoder bitrate");
        check(((Long)bridge.getMethod("recordQuality",int.class,int.class,int.class,int.class).invoke(null,2160,60,2,1))==((1080L<<32)|(30L<<16)),"encoder shape");
        java.lang.reflect.Method batch=bridge.getMethod("rankModelVideo",float[].class,float[].class,float[].class,int[].class,int.class,int[].class,int[].class);
        float[] k=new float[200],s=new float[200],c=new float[8];
        k[0]=2f;s[0]=.6f;c[0]=1f;k[25]=0f;s[25]=.7f;c[1]=1f;
        int[] batchOut=new int[5];
        check(((Integer)batch.invoke(null,k,s,c,new int[8],2,new int[]{0,-1,0},batchOut))==1 && batchOut[0]==1 && batchOut[1]==0,"native raw model tensor evidence");
        check(((Integer)batch.invoke(null,k,s,c,new int[8],9,new int[]{0,-1,0},batchOut))==-1,"native raw tensors bound");
        java.lang.reflect.Method rank=bridge.getMethod("rankVideo",int[].class,float[].class,int[].class,int[].class,int[].class);
        int[] tags=new int[5];
        check(((Integer)rank.invoke(null,new int[]{7,1,7,3,1,9},new float[]{.55f,.9f,.6f,.9f,.6f,.71f},new int[]{4,2},new int[]{3,5,4,90},tags))==3 && java.util.Arrays.equals(java.util.Arrays.copyOf(tags,4),new int[]{1,1,3,9}),"Native full video evidence ranking and dark state");
        check(((Integer)rank.invoke(null,new int[]{0},new float[]{.9f},new int[]{2},new int[]{},tags))==-1,"Malformed frame counts");
    }
}
