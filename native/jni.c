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
