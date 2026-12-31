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
