#include <jni.h>
#include <stdint.h>
#include <stddef.h>

extern int32_t pack_rgb(const int32_t*,size_t,uint8_t*,size_t);
JNIEXPORT jint JNICALL Java_com_bcam_app_NativeApp_packRgb(JNIEnv *env,jclass cls,jintArray pixels,jobject output) {
 (void)cls; if (!pixels || !output || (*env)->GetArrayLength(env,pixels)!=102400) return -1;
 if ((*env)->GetDirectBufferCapacity(env,output)!=307200) return -1;
 uint8_t *out=(*env)->GetDirectBufferAddress(env,output); if(!out) return -1;
 jint *p=(*env)->GetIntArrayElements(env,pixels,NULL); if(!p) return -1;
 jint result=pack_rgb(p,102400,out,307200); (*env)->ReleaseIntArrayElements(env,pixels,p,JNI_ABORT); return result;
}

extern int32_t detection_filter(const float*,const float*,size_t,float,int32_t,int32_t*,size_t);
JNIEXPORT jint JNICALL Java_com_bcam_app_NativeApp_filterDetections(JNIEnv *env,jclass cls,jfloatArray kinds,jfloatArray scores,jfloat count,jint classes,jintArray out){
 (void)cls; if(!kinds||!scores||!out)return -1;
 jsize n=(*env)->GetArrayLength(env,kinds),m=(*env)->GetArrayLength(env,out);
 if(n<0||n>25||m<n||m>25||(*env)->GetArrayLength(env,scores)!=n)return -1;
 jfloat k[25],s[25]; jint indices[25];
 (*env)->GetFloatArrayRegion(env,kinds,0,n,k);(*env)->GetFloatArrayRegion(env,scores,0,n,s);
 if((*env)->ExceptionCheck(env))return -1;
 jint result=detection_filter(k,s,(size_t)n,count,classes,indices,(size_t)m);
 if(result>0)(*env)->SetIntArrayRegion(env,out,0,result,indices);
 return (*env)->ExceptionCheck(env)?-1:result;
}

extern int32_t rank_video_tags(const int32_t*,const float*,size_t,const int32_t*,size_t,const int32_t*,size_t,int32_t*);
JNIEXPORT jint JNICALL Java_com_bcam_app_NativeApp_rankVideo(JNIEnv *env,jclass cls,jintArray ids,jfloatArray scores,jintArray counts,jintArray brightness,jintArray out) {
 (void)cls; if(!ids||!scores||!counts||!brightness||!out)return -1;
 jsize n=(*env)->GetArrayLength(env,ids),f=(*env)->GetArrayLength(env,counts),b=(*env)->GetArrayLength(env,brightness);
 if(n<0||n>200||f<0||f>8||b<0||b>8||(*env)->GetArrayLength(env,scores)!=n||(*env)->GetArrayLength(env,out)!=5)return -1;
 jint k[200],c[8],l[8],result[5]={0}; jfloat s[200];
 (*env)->GetIntArrayRegion(env,ids,0,n,k);(*env)->GetFloatArrayRegion(env,scores,0,n,s);
 (*env)->GetIntArrayRegion(env,counts,0,f,c);(*env)->GetIntArrayRegion(env,brightness,0,b,l);
 if((*env)->ExceptionCheck(env))return -1;
 jint count=rank_video_tags(k,s,(size_t)n,c,(size_t)f,l,(size_t)b,result);
 if(count>=0)(*env)->SetIntArrayRegion(env,out,0,count+1,result);
 return (*env)->ExceptionCheck(env)?-1:count;
}

#ifdef __ANDROID__
#include <android/bitmap.h>
extern int32_t pack_bitmap_rgba(const uint8_t*,size_t,size_t,uint8_t*,size_t);
JNIEXPORT jint JNICALL Java_com_bcam_app_NativeApp_packBitmap(JNIEnv *env,jclass cls,jobject bitmap,jobject output) {
 (void)cls;if(!bitmap||!output||(*env)->GetDirectBufferCapacity(env,output)!=307200)return -1;
 uint8_t *out=(*env)->GetDirectBufferAddress(env,output);if(!out)return -1;
 jclass bitmap_class=(*env)->FindClass(env,"android/graphics/Bitmap");
 if(!bitmap_class)return -1;
 jboolean is_bitmap=(*env)->IsInstanceOf(env,bitmap,bitmap_class);(*env)->DeleteLocalRef(env,bitmap_class);
 if(!is_bitmap)return -1;
 AndroidBitmapInfo info;
 if(AndroidBitmap_getInfo(env,bitmap,&info)!=ANDROID_BITMAP_RESULT_SUCCESS||info.width!=320||info.height!=320||info.format!=ANDROID_BITMAP_FORMAT_RGBA_8888||info.stride<1280||info.stride>8192)return -1;
 void *pixels=NULL;
 if(AndroidBitmap_lockPixels(env,bitmap,&pixels)!=ANDROID_BITMAP_RESULT_SUCCESS)return -1;
 jint result=pixels?pack_bitmap_rgba(pixels,(size_t)info.stride*319+1280,info.stride,out,307200):-1;
 if(AndroidBitmap_unlockPixels(env,bitmap)!=ANDROID_BITMAP_RESULT_SUCCESS)return -1;
 return (*env)->ExceptionCheck(env)?-1:result;
}
#else
JNIEXPORT jint JNICALL Java_com_bcam_app_NativeApp_packBitmap(JNIEnv *env,jclass cls,jobject bitmap,jobject output) {
 (void)env;(void)cls;(void)bitmap;(void)output;return -1;
}
#endif

extern int32_t rank_model_tensors(const float*,const float*,const float*,const int32_t*,size_t,const int32_t*,size_t,int32_t*);
JNIEXPORT jint JNICALL Java_com_bcam_app_NativeApp_rankModelVideo(JNIEnv *env,jclass cls,jfloatArray kinds,jfloatArray scores,jfloatArray counts,jintArray brightness,jint frames,jintArray classes,jintArray out){
 (void)cls;
 if(!kinds||!scores||!counts||!brightness||!classes||!out||frames<0||frames>8||
    (*env)->GetArrayLength(env,kinds)!=200||(*env)->GetArrayLength(env,scores)!=200||
    (*env)->GetArrayLength(env,counts)!=8||(*env)->GetArrayLength(env,brightness)!=8||(*env)->GetArrayLength(env,out)!=5)return -1;
 jsize n=(*env)->GetArrayLength(env,classes);if(n<=0||n>200)return -1;
 jfloat k[200],s[200],c[8];jint b[8],ids[200],result[5]={0};
 (*env)->GetFloatArrayRegion(env,kinds,0,200,k);(*env)->GetFloatArrayRegion(env,scores,0,200,s);
 (*env)->GetFloatArrayRegion(env,counts,0,8,c);(*env)->GetIntArrayRegion(env,brightness,0,8,b);
 (*env)->GetIntArrayRegion(env,classes,0,n,ids);
 if((*env)->ExceptionCheck(env))return -1;
 jint count=rank_model_tensors(k,s,c,b,(size_t)frames,ids,(size_t)n,result);
 if(count>=0)(*env)->SetIntArrayRegion(env,out,0,count+1,result);
 return (*env)->ExceptionCheck(env)?-1:count;
}

extern int32_t record_plan(int64_t,int64_t,int32_t,int32_t,int32_t,int32_t);
extern int64_t record_storage(int64_t,int64_t),record_remaining(int64_t,int32_t,int64_t),record_segment(int64_t,int32_t);
JNIEXPORT jint JNICALL Java_com_bcam_app_NativeApp_recordPlan(JNIEnv *env,jclass c,jlong free,jlong bits,jint battery,jboolean present,jboolean plugged,jint heat){
 (void)env;(void)c;return record_plan(free,bits,battery,present,plugged,heat);
}
JNIEXPORT jlong JNICALL Java_com_bcam_app_NativeApp_recordStorage(JNIEnv *env,jclass c,jlong free,jlong bits){
 (void)env;(void)c;return record_storage(free,bits);
}
JNIEXPORT jlong JNICALL Java_com_bcam_app_NativeApp_recordRemaining(JNIEnv *env,jclass c,jlong start,jint minutes,jlong now){
 (void)env;(void)c;return record_remaining(start,minutes,now);
}
JNIEXPORT jlong JNICALL Java_com_bcam_app_NativeApp_recordSegment(JNIEnv *env,jclass c,jlong bits,jint minutes){
 (void)env;(void)c;return record_segment(bits,minutes);
}

extern int32_t record_bitrate(int32_t,int32_t,int32_t,int32_t,int32_t);
extern int64_t record_quality(int32_t,int32_t,int32_t,int32_t);
JNIEXPORT jint JNICALL Java_com_bcam_app_NativeApp_recordBitrate(JNIEnv *env,jclass c,jint w,jint h,jint fps,jint quality,jboolean hevc){
    (void)env;(void)c;return record_bitrate(w,h,fps,quality,hevc);
}
JNIEXPORT jlong JNICALL Java_com_bcam_app_NativeApp_recordQuality(JNIEnv *env,jclass c,jint resolution,jint fps,jint quality,jint level){
    (void)env;(void)c;return record_quality(resolution,fps,quality,level);
}

extern int32_t video_rank_facets(const int32_t*,size_t,const int32_t*,size_t,int32_t,int32_t,int32_t*);
JNIEXPORT jint JNICALL Java_com_bcam_app_NativeApp_rankFacets(JNIEnv *env,jclass c,jintArray ids,jintArray rows,jint keys,jint dark,jintArray output){
    (void)c;if(!ids||!rows||!output||(*env)->GetArrayLength(env,output)!=6||keys<0||keys>256)return -1;
    jsize n=(*env)->GetArrayLength(env,ids),m=(*env)->GetArrayLength(env,rows);
    if(n<0||n>8192||m<0||m>2048)return -1;
    jint packed[8192],sizes[2048],out[6];
    if(n)(*env)->GetIntArrayRegion(env,ids,0,n,packed);
    if(m)(*env)->GetIntArrayRegion(env,rows,0,m,sizes);
    if((*env)->ExceptionCheck(env))return -1;
    jint count=video_rank_facets(packed,(size_t)n,sizes,(size_t)m,keys,dark,out);
    if(count>0&&count<=6)(*env)->SetIntArrayRegion(env,output,0,count,out);
    return (*env)->ExceptionCheck(env)?-1:count;
}
extern int32_t video_sample_times(int64_t,int64_t*);
JNIEXPORT jlongArray JNICALL Java_com_bcam_app_NativeApp_sampleTimes(JNIEnv *env,jclass c,jlong duration){
    (void)c;int64_t values[8];jint n=video_sample_times(duration,values);if(n<1||n>8)return NULL;
    jlong out[8];for(int i=0;i<n;i++)out[i]=(jlong)values[i];
    jlongArray result=(*env)->NewLongArray(env,n);
    if(result)(*env)->SetLongArrayRegion(env,result,0,n,out);
    return (*env)->ExceptionCheck(env)?NULL:result;
}
