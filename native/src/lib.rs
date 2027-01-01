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

// Fixed model budget, stable tie order identical to the first accepted label in Kotlin.
const TAG_BUDGET: usize = 8 * 25;
fn rank_video(ids: &[i32], scores: &[f32], counts: &[i32], brightness: &[i32], out: &mut [i32]) -> Option<usize> {
    if ids.len() > TAG_BUDGET || scores.len() != ids.len() || counts.len() > 8 || brightness.len() > 8 || out.len() != 5 { return None; }
    let mut total = 0usize;
    for &count in counts {
        if !(0..=25).contains(&count) { return None; }
        total += count as usize;
    }
    if total != ids.len() || ids.iter().any(|&id| !(0..TAG_BUDGET as i32).contains(&id)) { return None; }
    let mut order = [0usize; TAG_BUDGET];
    let mut used = 0usize;
    let mut appearances = [0u8; TAG_BUDGET];
    let mut sums = [0f64; TAG_BUDGET];
    let mut certain = [false; TAG_BUDGET];
    let mut offset = 0usize;
    for &count in counts {
        let mut max = [0f32; TAG_BUDGET];
        let mut frame = [0usize; 25];
        let mut frame_len = 0usize;
        for i in offset..offset + count as usize {
            let score = scores[i];
            if !score.is_finite() || !(0.5..=1.0).contains(&score) { continue; }
            let id = ids[i] as usize;
            if max[id] == 0.0 { frame[frame_len] = id; frame_len += 1; }
            max[id] = max[id].max(score);
        }
        for &id in &frame[..frame_len] {
            if appearances[id] == 0 { order[used] = id; used += 1; }
            appearances[id] += 1;
            sums[id] += max[id] as f64;
            certain[id] |= max[id] >= 0.7;
        }
        offset += count as usize;
    }
    let dark = !brightness.is_empty() && brightness.iter().filter(|&&b| b < 14).count() * 4 >= brightness.len() * 3;
    out[0] = i32::from(dark);
    let mut best = [0usize; 4];
    let mut len = 0usize;
    for &id in &order[..used] {
        if appearances[id] < 2 && !certain[id] { continue; }
        let pos = best[..len].iter().position(|&other| sums[id] > sums[other]).unwrap_or(len);
        if pos == 4 { continue; }
        if len < 4 { len += 1; }
        for j in (pos + 1..len).rev() { best[j] = best[j - 1]; }
        best[pos] = id;
    }
    for i in 0..len { out[i + 1] = best[i] as i32; }
    Some(len)
}
// SAFETY: JNI checks lengths and uses five distinct bounded C stack arrays.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn rank_video_tags(ids: *const i32, scores: *const f32, n: usize, counts: *const i32, frames: usize, brightness: *const i32, b: usize, out: *mut i32) -> i32 {
    if ids.is_null() || scores.is_null() || counts.is_null() || brightness.is_null() || out.is_null() || n > TAG_BUDGET || frames > 8 || b > 8 { return -1; }
    rank_video(unsafe {core::slice::from_raw_parts(ids,n)}, unsafe {core::slice::from_raw_parts(scores,n)}, unsafe {core::slice::from_raw_parts(counts,frames)}, unsafe {core::slice::from_raw_parts(brightness,b)}, unsafe {core::slice::from_raw_parts_mut(out,5)}).map(|x| x as i32).unwrap_or(-1)
}
#[cfg(test)]
mod ranking_tests {
    use super::*;
    #[test] fn stable_dedup_rank_and_dark() {
        let mut out = [-1;5];
        assert_eq!(rank_video(&[7,1,7,3,1,9,2], &[0.55,0.9,0.6,0.9,0.6,0.71,f32::NAN], &[4,3], &[3,5,4,90], &mut out), Some(3));
        assert_eq!(&out[..4], &[1,1,3,9]);
        assert_eq!(rank_video(&[8,6,2,7,5], &[0.9;5], &[5], &[], &mut out), Some(4));
        assert_eq!(out, [0,8,6,2,7]);
    }
    #[test] fn exact_shape_and_max_budget() {
        let mut out = [-1;5];
        assert_eq!(rank_video(&[0], &[0.8], &[2], &[], &mut out), None);
        assert_eq!(rank_video(&[-1], &[0.8], &[1], &[], &mut out), None);
        assert_eq!(rank_video(&[0;200], &[0.6;200], &[25;8], &[13;8], &mut out), Some(1));
        assert_eq!(&out[..2], &[1,0]);
        assert_eq!(rank_video(&[], &[], &[], &[], &mut out), Some(0));
    }
}
