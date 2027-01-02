#![cfg_attr(not(test), no_std)]
// No runtime, allocator, or third-party dependencies are needed by this bounded kernel.
#[cfg(not(test))]
unsafe extern "C" { fn abort() -> !; }
#[cfg(not(test))]
#[panic_handler]
fn panic(_: &core::panic::PanicInfo<'_>) -> ! { unsafe { abort() } }

const PIXELS:usize=320*320;
// At most 6,400 samples * 255, so the complete sum fits u32.
fn luminance(r:u8,g:u8,b:u8)->u32 {
    (299*u32::from(r)+587*u32::from(g)+114*u32::from(b))/1000
}
fn pack(pixels:&[i32], out:&mut [u8])->Option<i32> {
    if pixels.len()!=PIXELS || out.len()!=PIXELS*3 {return None;}
    let mut sum=0u32;
    // Exactly one brightness sample per block of 16, no per-pixel modulo.
    for (block,dest) in pixels.chunks_exact(16).zip(out.chunks_exact_mut(48)) {
        for (&p,d) in block.iter().zip(dest.chunks_exact_mut(3)) {
            d.copy_from_slice(&[(p>>16) as u8,(p>>8) as u8,p as u8]);
        }
        let p=block[0];
        sum+=luminance((p>>16) as u8,(p>>8) as u8,p as u8);
    }
    Some((sum/(PIXELS/16) as u32) as i32)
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
    // Reuse the frame maximum table; clear only IDs touched by this frame.
    let mut max = [0f32; TAG_BUDGET];
    for &count in counts {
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
            max[id] = 0.0;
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
    fn rank_video_reference(ids: &[i32], scores: &[f32], counts: &[i32], brightness: &[i32], out: &mut [i32]) -> Option<usize> {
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

    #[test] fn sparse_frame_reset_matches_original_ranking() {
        let mut seed=43u32;
        for case in 0..512 {
            let frames=case%9;
            let counts:Vec<i32>=(0..frames).map(|i| ((case+i*7)%26) as i32).collect();
            let total=counts.iter().sum::<i32>() as usize;
            let mut ids=Vec::new();
            let mut scores=Vec::new();
            for i in 0..total {
                seed=seed.wrapping_mul(1664525).wrapping_add(1013904223);
                ids.push(if case%3==0 { (seed%5) as i32 } else { (seed%200) as i32 });
                scores.push(match (case+i)%11 {0=>f32::NAN,1=>f32::INFINITY,2=>0.49,3=>0.5,4=>0.7,5=>1.1,_=>(seed%101) as f32/100.0});
            }
            let brightness:Vec<i32>=(0..frames).map(|i| ((case+i*3)%30) as i32).collect();
            let mut actual=[-1;5];let mut expected=actual;
            assert_eq!(rank_video(&ids,&scores,&counts,&brightness,&mut actual),rank_video_reference(&ids,&scores,&counts,&brightness,&mut expected));
            assert_eq!(actual,expected,"case {case}");
        }
        let mut out=[-1;5];
        assert_eq!(rank_video(&[7,7,7], &[0.9,0.5,0.5], &[1,1,1], &[], &mut out),Some(1));
        assert_eq!(out[1],7);
    }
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

// AndroidBitmap's RGBA_8888 rows may include stride padding. Only opaque sRGB
// is eligible for this fast path (Kotlin checks color space, we check all alpha).
const SIDE: usize = 320;
const ROW_RGBA: usize = SIDE * 4;
const MAX_STRIDE: usize = 8192;
fn pack_opaque_rgba(bytes: &[u8], stride: usize, out: &mut [u8]) -> Option<i32> {
    if !(ROW_RGBA..=MAX_STRIDE).contains(&stride) || out.len() != PIXELS * 3 { return None; }
    let needed = stride * (SIDE - 1) + ROW_RGBA;
    if bytes.len() != needed { return None; }
    let mut sum = 0u32;
    for row in 0..SIDE {
        let pixels = &bytes[row * stride..row * stride + ROW_RGBA];
        let dest = &mut out[row * SIDE * 3..(row + 1) * SIDE * 3];
        // 320 pixels is divisible by 16; preserve row padding and alpha checks.
        for (block,dest) in pixels.chunks_exact(64).zip(dest.chunks_exact_mut(48)) {
            for (p,d) in block.chunks_exact(4).zip(dest.chunks_exact_mut(3)) {
                if p[3] != 255 { return None; } // fallback overwrites the entire tensor
                d.copy_from_slice(&p[..3]);
            }
            sum += luminance(block[0],block[1],block[2]);
        }
    }
    Some((sum / (PIXELS / 16) as u32) as i32)
}
// SAFETY: Android C shim confirms exact width/height/format, nonoverlapping Java
// Bitmap and direct ByteBuffer, and holds the bitmap lock until this call returns.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn pack_bitmap_rgba(p: *const u8, n: usize, stride: usize, out: *mut u8, m: usize) -> i32 {
    if p.is_null() || out.is_null() || !(ROW_RGBA..=MAX_STRIDE).contains(&stride) || n != stride * (SIDE - 1) + ROW_RGBA || m != PIXELS*3 { return -1; }
    pack_opaque_rgba(unsafe {core::slice::from_raw_parts(p,n)},stride,unsafe {core::slice::from_raw_parts_mut(out,m)}).unwrap_or(-1)
}
#[cfg(test)]mod bitmap_tests {
    use super::*;
    #[test]fn padded_rgba_exactly_matches_original_argb(){
        let stride=ROW_RGBA+28;let mut bytes=vec![0u8;stride*(SIDE-1)+ROW_RGBA];let mut pixels=vec![0i32;PIXELS];
        let mut expected=vec![0u8;PIXELS*3];let mut actual=expected.clone();
        for(i,p)in pixels.iter_mut().enumerate(){let v=(i as u32).wrapping_mul(0xff12a5ab)|0xff000000;*p=v as i32;let k=(i/SIDE)*stride+(i%SIDE)*4;bytes[k..k+4].copy_from_slice(&[(v>>16)as u8,(v>>8)as u8,v as u8,255]);}
        assert_eq!(pack_opaque_rgba(&bytes,stride,&mut actual),pack(&pixels,&mut expected));assert_eq!(actual,expected);
        bytes[3]=254;assert_eq!(pack_opaque_rgba(&bytes,stride,&mut actual),None);
    }
    #[test]fn brightness_sampling_and_padding_match_independent_reference(){
        for stride in [ROW_RGBA,ROW_RGBA+1,ROW_RGBA+28,MAX_STRIDE] {
            let mut bytes=vec![17u8;stride*(SIDE-1)+ROW_RGBA];
            let mut argb=vec![0i32;PIXELS];
            let mut expected=vec![0u8;PIXELS*3];
            let mut sum=0u64;
            for (i,p) in argb.iter_mut().enumerate(){
                let (r,g,b)=if i%16==0 {((i/16) as u8,(i/32) as u8,255u8)}
                    else {(255u8,0u8,17u8)};
                *p=(0xff000000u32|((r as u32)<<16)|((g as u32)<<8)|b as u32) as i32;
                let k=(i/SIDE)*stride+(i%SIDE)*4;
                bytes[k..k+4].copy_from_slice(&[r,g,b,255]);
                expected[i*3..i*3+3].copy_from_slice(&[r,g,b]);
                if i%16==0 {sum+=(299*r as u64+587*g as u64+114*b as u64)/1000;}
            }
            let brightness=Some((sum/(PIXELS/16) as u64) as i32);
            let mut out=vec![0u8;PIXELS*3];
            assert_eq!(pack(&argb,&mut out),brightness);
            assert_eq!(out,expected);
            assert_eq!(pack_opaque_rgba(&bytes,stride,&mut out),brightness);
            assert_eq!(out,expected);
            // Reject alpha at the last pixel, not only brightness samples.
            let end=bytes.len()-1;
            bytes[end]=254;
            assert_eq!(pack_opaque_rgba(&bytes,stride,&mut out),None);
        }
    }
    #[test]fn malformed_dimensions_and_bounds(){
        let mut out=vec![0;PIXELS*3];assert_eq!(pack_opaque_rgba(&[],ROW_RGBA,&mut out),None);
        assert_eq!(pack_opaque_rgba(&[],usize::MAX,&mut out),None);
        let pixels=vec![255;PIXELS*4];assert_eq!(pack_opaque_rgba(&pixels,ROW_RGBA,&mut out),Some(255));
        assert_eq!(pack_opaque_rgba(&pixels,ROW_RGBA-1,&mut out),None);
        assert_eq!(pack_opaque_rgba(&pixels,ROW_RGBA,&mut out[..10]),None);
    }
}

// Validate all raw model tensors and map canonical class IDs in one bounded batch,
// reusing the original stable per-frame evidence ranking implementation.
fn rank_model_video(kinds:&[f32],scores:&[f32],counts:&[f32],brightness:&[i32],
                    frames:usize,classes:&[i32],out:&mut[i32])->Option<usize>{
    if kinds.len()!=TAG_BUDGET||scores.len()!=TAG_BUDGET||counts.len()!=8||brightness.len()!=8
       ||frames>8||classes.is_empty()||classes.len()>TAG_BUDGET||out.len()!=5{return None;}
    for &id in classes {
        if id < -1 || id>=classes.len() as i32 || (id>=0&&classes[id as usize]!=id){return None;}
    }
    let mut ids=[0i32;TAG_BUDGET];
    let mut accepted_scores=[0f32;TAG_BUDGET];
    let mut accepted_counts=[0i32;8];
    let mut indices=[0i32;25];
    let mut used=0;
    for frame in 0..frames {
        let start=frame*25;
        let n=detection_indices(&kinds[start..start+25],&scores[start..start+25],
            counts[frame],classes.len() as i32,&mut indices)?;
        for &index in &indices[..n] {
            let i=start+index as usize;
            let class=classes[kinds[i] as usize];
            if class<0{continue;}
            ids[used]=class;
            accepted_scores[used]=scores[i];
            used+=1;accepted_counts[frame]+=1;
        }
    }
    rank_video(&ids[..used],&accepted_scores[..used],&accepted_counts[..frames],&brightness[..frames],out)
}
// SAFETY: JNI ensures exact sizes and uses six nonoverlapping bounded stack buffers.
#[unsafe(no_mangle)]pub unsafe extern "C" fn rank_model_tensors(k:*const f32,s:*const f32,c:*const f32,b:*const i32,
    frames:usize,classes:*const i32,n:usize,out:*mut i32)->i32{
    if k.is_null()||s.is_null()||c.is_null()||b.is_null()||classes.is_null()||out.is_null()
        ||frames>8||n==0||n>TAG_BUDGET{return -1;}
    rank_model_video(unsafe{core::slice::from_raw_parts(k,TAG_BUDGET)},unsafe{core::slice::from_raw_parts(s,TAG_BUDGET)},
        unsafe{core::slice::from_raw_parts(c,8)},unsafe{core::slice::from_raw_parts(b,8)},frames,
        unsafe{core::slice::from_raw_parts(classes,n)},unsafe{core::slice::from_raw_parts_mut(out,5)}).map(|n|n as i32).unwrap_or(-1)
}
#[cfg(test)]mod tensor_batch_tests{
    use super::*;
    #[test]fn gaps_duplicates_bad_counts_and_reset(){
        let mut k=[0f32;200];let mut s=[0f32;200];let mut c=[0f32;8];let mut b=[90;8];let mut out=[-1;5];
        k[..5].copy_from_slice(&[0.,2.,1.,5.,f32::NAN]);s[..5].copy_from_slice(&[0.55,0.8,0.99,0.99,0.99]);
        k[25..28].copy_from_slice(&[0.,3.,4.]);s[25..28].copy_from_slice(&[0.9,0.8,0.8]);
        c[0]=5.;c[1]=3.;c[2]=25.5;b[..4].copy_from_slice(&[3,4,5,90]);
        let classes=[0,-1,0,3,4];
        assert_eq!(rank_model_video(&k,&s,&c,&b,4,&classes,&mut out),Some(3));
        assert_eq!(&out[..4],&[1,0,3,4]);
        assert_eq!(rank_model_video(&k,&s,&c,&b,1,&classes,&mut out),Some(1));
        assert_eq!(out[1],0);
        assert_eq!(rank_model_video(&k,&s,&c,&b,0,&classes,&mut out),Some(0));
        assert_eq!(rank_model_video(&k,&s,&c,&b,9,&classes,&mut out),None);
        assert_eq!(rank_model_video(&k,&s,&c,&b,1,&[1,0],&mut out),None);
    }
}

// Recorder domain policy. Android owns recorder/camera actions, timers and phone readings.
fn reserve(bits: i64) -> i64 {300_000_000.max((bits.max(0)/8).saturating_mul(90))}
fn storage_ms(free: i64, bits: i64) -> i64 {
    if bits<=0 {0} else { (free.saturating_sub(reserve(bits)).max(0)/(bits/8).max(1)).saturating_mul(1000) }
}
fn recording_plan(free:i64,bits:i64,battery:i32,has_battery:bool,plugged:bool,heat:i32)->i32 {
    let stop=if free<reserve(bits){1}else if has_battery&&!plugged&&battery<=5{2}else if heat>=5{3}else{0};
    let quality=if heat>=4{2}else if heat>=3||(has_battery&&!plugged&&battery<=15)||storage_ms(free,bits)<600_000{1}else{0};
    stop | (quality<<2)
}
#[unsafe(no_mangle)]
pub extern "C" fn record_plan(free:i64,bits:i64,battery:i32,has_battery:i32,plugged:i32,heat:i32)->i32 {
    if !(0..=1).contains(&has_battery)||!(0..=1).contains(&plugged) {return -1}
    recording_plan(free,bits,battery,has_battery==1,plugged==1,heat)
}
#[unsafe(no_mangle)]
pub extern "C" fn record_storage(free:i64,bits:i64)->i64{storage_ms(free,bits)}
#[unsafe(no_mangle)]
pub extern "C" fn record_remaining(start:i64,minutes:i32,now:i64)->i64 {
    if minutes<=0{return -1}
    start.saturating_add(i64::from(minutes)*60_000).saturating_sub(now).max(0)
}
#[unsafe(no_mangle)]
pub extern "C" fn record_segment(bits:i64,minutes:i32)->i64 {
    (bits/8).saturating_mul(i64::from(minutes)).saturating_mul(60).clamp(50_000_000,3_900_000_000)
}
#[cfg(test)]
mod recording_policy_tests {
    use super::*;
    #[test]fn precedence_and_quality(){
        assert_eq!(recording_plan(299_000_000,8_000_000,1,true,false,6),9);
        assert_eq!(recording_plan(900_000_000,8_000_000,5,true,false,2),6);
        assert_eq!(recording_plan(900_000_000,8_000_000,10,true,true,5),11);
        assert_eq!(recording_plan(900_000_000,8_000_000,0,false,false,0),0);
        assert_eq!(recording_plan(899_999_999,8_000_000,80,true,false,0),4);
    }
    #[test]fn limits_and_saturation(){
        assert_eq!(storage_ms(900_000_000,8_000_000),600_000);
        assert_eq!(storage_ms(i64::MIN,i64::MAX),0);
        assert_eq!(storage_ms(i64::MAX,1),i64::MAX);
        assert_eq!(record_remaining(10,0,20),-1);
        assert_eq!(record_remaining(10,1,60010),0);
        assert_eq!(record_remaining(i64::MAX-20,1,i64::MAX-10),10);
        assert_eq!(record_segment(8_000_000,1),60_000_000);
        assert_eq!(record_segment(i64::MAX,i32::MAX),3_900_000_000);
    }
}

// Encoder policy uses the exact original ordered integer/floating calculation.
// Reject impossible vendor dimensions rather than silently changing their arithmetic.
#[unsafe(no_mangle)]
pub extern "C" fn record_bitrate(width:i32,height:i32,fps:i32,quality:i32,hevc:i32)->i32 {
    if !(1..=16384).contains(&width)||!(1..=16384).contains(&height)||!(1..=240).contains(&fps)||!(0..=1).contains(&hevc){return -1}
    let bpp=match (quality,hevc){(0,1)=>0.05,(0,0)=>0.09,(2,1)=>0.12,(2,0)=>0.20,(_,1)=>0.08,_=>0.14};
    (((i64::from(width)*i64::from(height)*i64::from(fps)) as f64*bpp) as i64).clamp(1_000_000,100_000_000) as i32
}
/// Packs a validated resolution, fps and quality. Negative means portable fallback.
#[unsafe(no_mangle)]
pub extern "C" fn record_quality(resolution:i32,fps:i32,quality:i32,level:i32)->i64 {
    if !(1..=16384).contains(&resolution)||!(1..=240).contains(&fps)||!(0..=2).contains(&quality)||!(0..=2).contains(&level){return -1}
    let (r,f,q)=match level{0=>(resolution,fps,quality),1=>(resolution.min(1080),fps.min(30),0),_=>(720,fps.min(24),0)};
    (i64::from(r)<<32)|(i64::from(f)<<16)|i64::from(q)
}
#[cfg(test)]mod encoding_policy_tests{
    use super::*;
    #[test]fn bitrate_bounds_and_lighter_shape(){
        assert_eq!(record_bitrate(1920,1080,30,1,1),4_976_640);
        assert_eq!(record_bitrate(1,1,1,1,1),1_000_000);
        assert_eq!(record_bitrate(16384,16384,240,2,0),100_000_000);
        assert_eq!(record_bitrate(-1,1080,30,1,1),-1);
        assert_eq!(record_quality(2160,60,2,1),(1080<<32)|(30<<16));
        assert_eq!(record_quality(2160,60,2,2),(720<<32)|(24<<16));
    }
}

// Video facets: sorted numeric IDs reflect Java lexical order. Ignore
// duplicate labels within one video, but count a separate dark marker.
fn rank_facets(ids:&[i32],rows:&[i32],keys:usize,dark:i32,out:&mut [i32])->Option<usize> {
    if ids.len()>8192||rows.len()>2048||keys>256||out.len()!=6||dark< -1||dark>=keys as i32{return None;}
    let mut counts=[0u32;256];let mut seen=[0u16;256];let mut offset=0usize;
    for (i,&row) in rows.iter().enumerate(){
        let dark_row=row<0;
        let size=if dark_row {-(i64::from(row))-1}else{i64::from(row)};
        let size=usize::try_from(size).ok()?;
        let end=offset.checked_add(size)?;
        let epoch=(i+1) as u16;
        for &id in ids.get(offset..end)? {
            let index=usize::try_from(id).ok()?;
            if index>=keys{return None;}
            if seen[index]!=epoch{seen[index]=epoch;counts[index]+=1;}
        }
        if dark_row{
            let index=usize::try_from(dark).ok()?;
            counts[index]+=1;
        }
        offset=end;
    }
    if offset!=ids.len(){return None;}
    let mut best=[0usize;6];let mut n=0usize;
    for key in 0..keys {
        if counts[key]==0||counts[key]>=rows.len() as u32{continue;}
        let mut rank=0usize;
        while rank<n&&counts[best[rank]]>=counts[key]{rank+=1;}
        if rank==6 {continue;}
        if n<6 {n+=1;}
        for i in (rank+1..n).rev(){best[i]=best[i-1];}
        best[rank]=key;
    }
    for (dest,&key) in out.iter_mut().zip(&best[..n]){*dest=key as i32;}
    Some(n)
}
// SAFETY: JNI bounds and copies both input arrays and a writable six-entry output.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn video_rank_facets(ids:*const i32,n:usize,rows:*const i32,m:usize,keys:i32,dark:i32,out:*mut i32)->i32{
    if ids.is_null()||rows.is_null()||out.is_null()||n>8192||m>2048||!(0..=256).contains(&keys){return -1;}
    rank_facets(unsafe{core::slice::from_raw_parts(ids,n)},unsafe{core::slice::from_raw_parts(rows,m)},
        keys as usize,dark,unsafe{core::slice::from_raw_parts_mut(out,6)}).map(|n|n as i32).unwrap_or(-1)
}
fn sample_times(duration_ms:i64,out:&mut [i64;8])->Option<usize>{
    if duration_ms<=0{out[0]=0;return Some(1);}
    if duration_ms>i64::MAX/1000{return None;}
    let n=if duration_ms<8000{3}else{8};
    // The bound above also ensures the numerator with multiplier <=15 fits.
    for (i,time) in out[..n].iter_mut().enumerate(){*time=(duration_ms*(2*i+1) as i64/(2*n) as i64)*1000;}
    Some(n)
}
// SAFETY: C supplies exactly eight output longs. Invalid input writes nothing.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn video_sample_times(duration_ms:i64,out:*mut i64)->i32 {
    if out.is_null(){return -1;}
    let mut values=[0i64;8];
    let Some(n)=sample_times(duration_ms,&mut values) else{return -1;};
    unsafe{core::slice::from_raw_parts_mut(out,n)}.copy_from_slice(&values[..n]);
    n as i32
}
#[cfg(test)]mod facet_schedule_tests{
    use super::*;
    #[test]fn generated_facet_rank_matches_per_video_reference(){
        let mut seed=67u64;
        for videos in 0..=256{
            let mut rows=Vec::new();let mut ids=Vec::new();let mut counts=[0u32;91];
            for _ in 0..videos{
                seed=seed.wrapping_mul(6364136223846793005).wrapping_add(1);
                let len=(seed%9) as usize;let dark=seed%5==0;
                let mut distinct=std::collections::BTreeSet::new();
                for _ in 0..len {seed=seed.wrapping_mul(6364136223846793005).wrapping_add(1);
                    let id=(seed%91) as i32;ids.push(id);distinct.insert(id);}
                for id in distinct{counts[id as usize]+=1;}
                if dark{counts[90]+=1;}
                rows.push(if dark {-(len as i32)-1}else{len as i32});
            }
            let mut expected:Vec<_>=(0..91).filter(|&id|counts[id]>0&&counts[id]<videos as u32).collect();
            expected.sort_by_key(|&id|(core::cmp::Reverse(counts[id]),id));expected.truncate(6);
            let mut out=[-1;6];let n=rank_facets(&ids,&rows,91,90,&mut out).unwrap();
            assert_eq!(&out[..n],&expected.iter().map(|&i|i as i32).collect::<Vec<_>>());
        }
        let mut out=[-99;6];
        for (ids,rows,keys,dark) in [(&[0][..],&[2][..],1,-1),(&[1][..],&[1][..],1,-1),
            (&[][..],&[-1][..],1,-1),(&[][..],&[i32::MIN][..],1,0)] {
            assert!(rank_facets(ids,rows,keys,dark,&mut out).is_none());
            assert_eq!(out,[-99;6]);
        }
    }
    #[test]fn frame_schedule_matches_original_sampling_and_rejects_overflow(){
        for duration in [-100,0,1,2,7999,8000,8001,60_000,i64::MAX/1000]{
            let mut out=[-99;8];let n=sample_times(duration,&mut out).unwrap();
            if duration<=0{assert_eq!(&out[..n],&[0]);continue;}
            let count=if duration<8000{3}else{8};
            assert_eq!(n,count);
            for(i,&at)in out[..n].iter().enumerate(){
                let reference=((i128::from(duration)*(2*i+1) as i128/(2*n) as i128)*1000) as i64;
                assert_eq!(at,reference);
            }
        }
        let mut out=[-99;8];assert!(sample_times(i64::MAX/1000+1,&mut out).is_none());assert_eq!(out,[-99;8]);
    }
}
