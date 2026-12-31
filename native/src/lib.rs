#![cfg_attr(not(test), no_std)]
// No runtime, allocator, or third-party dependencies are needed by this bounded kernel.
#[cfg(not(test))]
unsafe extern "C" { fn abort() -> !; }
#[cfg(not(test))]
#[panic_handler]
fn panic(_: &core::panic::PanicInfo<'_>) -> ! { unsafe { abort() } }

const PIXELS:usize=320*320;
fn pack(pixels:&[i32], out:&mut [u8])->Option<i32> {
    if pixels.len()!=PIXELS || out.len()!=PIXELS*3 {return None;}
    let mut sum=0u64;
    for (i,(&p,d)) in pixels.iter().zip(out.chunks_exact_mut(3)).enumerate() {
        let r=((p>>16)&255) as u8;
        let g=((p>>8)&255) as u8;
        let b=(p&255) as u8;
        d.copy_from_slice(&[r,g,b]);
        if i%16==0 {sum+=(299*r as u64+587*g as u64+114*b as u64)/1000;}
    }
    Some((sum/(PIXELS/16) as u64) as i32)
}
// SAFETY: C verifies exact counts and nonoverlapping Java array/direct-buffer storage.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn pack_rgb(p:*const i32,n:usize,out:*mut u8,m:usize)->i32 {
    if p.is_null() || out.is_null() || n!=PIXELS || m!=PIXELS*3 {return -1}
    pack(unsafe{core::slice::from_raw_parts(p,n)},unsafe{core::slice::from_raw_parts_mut(out,m)}).unwrap_or(-1)
}
#[cfg(test)] mod tests{
use super::*;
#[test] fn patterns(){let mut p=vec![0i32;PIXELS];let mut o=vec![0u8;PIXELS*3];for (i,v) in p.iter_mut().enumerate(){*v=(i as u32).wrapping_mul(0xff12a5ab) as i32;}
let expected=p.iter().step_by(16).map(|&x|(299*((x>>16)&255)+587*((x>>8)&255)+114*(x&255))/1000).map(i64::from).sum::<i64>()/(PIXELS as i64/16);
assert_eq!(pack(&p,&mut o),Some(expected as i32));for (x,d) in p.iter().zip(o.chunks_exact(3)){assert_eq!(d,&[(x>>16) as u8,(x>>8) as u8,*x as u8]);}}
#[test] fn limits(){assert_eq!(pack(&[],&mut[]),None);assert_eq!(unsafe{pack_rgb(std::ptr::null(),0,std::ptr::null_mut(),0)},-1);}
}

// Fixed model-output budget: reject malformed count/classes/confidences before tags are created.
fn detection_indices(kinds:&[f32], scores:&[f32], count:f32, classes:i32, out:&mut [i32])->Option<usize> {
    let n=kinds.len();
    if n>25||scores.len()!=n||out.len()<n||classes<=0||classes>1000{return None}
    if !count.is_finite()||count<0.0||count>n as f32||count!=(count as usize) as f32{return Some(0)}
    let mut kept=0;
    for i in 0..count as usize {
        let k=kinds[i];let score=scores[i];
        if k.is_finite()&&k>=0.0&&k<classes as f32&&k==(k as i32) as f32&&score.is_finite()&&(0.0..=1.0).contains(&score) {
            out[kept]=i as i32;kept+=1;
        }
    }
    Some(kept)
}
// SAFETY: JNI validates lengths, and the three arrays are distinct C stack storage.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn detection_filter(k:*const f32,s:*const f32,n:usize,count:f32,classes:i32,out:*mut i32,m:usize)->i32 {
    if k.is_null()||s.is_null()||out.is_null()||n>25||m<n||m>25{return -1}
    detection_indices(unsafe{core::slice::from_raw_parts(k,n)},unsafe{core::slice::from_raw_parts(s,n)},count,classes,unsafe{core::slice::from_raw_parts_mut(out,m)}).map(|x|x as i32).unwrap_or(-1)
}
#[cfg(test)]mod detection_tests {use super::*;
#[test]fn malformed_is_not_a_person(){let k=[0.0,f32::NAN,2.5,3.0,4.0,5.0,200.0,6.0];let s=[0.8,0.9,0.8,f32::INFINITY,1.1,-0.2,0.7,0.6];let mut out=[-1;8];assert_eq!(detection_indices(&k,&s,8.0,90,&mut out),Some(2));assert_eq!(&out[..2],&[0,7]);assert_eq!(detection_indices(&k,&s,f32::NAN,90,&mut out),Some(0));assert_eq!(detection_indices(&k,&s,8.5,90,&mut out),Some(0));assert_eq!(detection_indices(&k,&s,8.0,90,&mut out[..2]),None);}
}
