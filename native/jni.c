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
