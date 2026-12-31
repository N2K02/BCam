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
