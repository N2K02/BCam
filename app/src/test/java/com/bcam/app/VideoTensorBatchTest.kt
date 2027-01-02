package com.bcam.app

import org.junit.Assert.*
import org.junit.Test

class VideoTensorBatchTest {
    private val names = listOf("person", "", "dog", "dog", "tree", "car")
    private data class Frame(val kind:FloatArray,val score:FloatArray,val count:Float,val light:Int)
    private fun previous(frames: List<Frame>, native:Boolean): VideoTags? {
        if (frames.isEmpty()) return null
        val indices=IntArray(25)
        val seen=frames.map { frame ->
            val n=DetectionOutputs.select(frame.kind,frame.score,frame.count,names.size,indices,native)
            (0 until n).mapNotNull { j ->
                val i=indices[j]
                names[frame.kind[i].toInt()].takeIf(String::isNotEmpty)?.let { Seen(it,frame.score[i]) }
            }
        }
        return VideoTagPolicy.tags(seen,frames.map {it.light},native)
    }
    @Test fun batchMatchesPriorPipelineAndReset() {
        if (java.lang.Boolean.getBoolean("n2k02.native.required")) assertTrue(NativeApp.AVAILABLE)
        val rng=java.util.Random(89)
        val cases=List(3000) { List(rng.nextInt(9)) {
            Frame(FloatArray(25){listOf(0f,1f,2f,3f,4f,5f,6f,-1f,1.5f,Float.NaN)[rng.nextInt(10)]},
                FloatArray(25){listOf(.49f,.5f,.6f,.7f,.9f,1f,1.1f,Float.NaN)[rng.nextInt(8)]},
                if(rng.nextInt(8)==0)Float.NaN else rng.nextInt(26).toFloat(),rng.nextInt(30))
        } }
        val batch=VideoTensorBatch(names)
        fun rank(frames:List<Frame>, native:Boolean):VideoTags? {
            batch.reset()
            frames.forEach { batch.append(it.kind,it.score,it.count,it.light) }
            return batch.finish(native)
        }
        for(frames in cases) {
            val expected=previous(frames,false)
            assertEquals(expected,rank(frames,false))
            assertEquals(expected,rank(frames,true))
            if(NativeApp.AVAILABLE&&frames.isNotEmpty()) assertTrue(batch.rankedNatively)
        }
        batch.reset();assertNull(batch.finish())
        if(NativeApp.AVAILABLE){
            fun time(modern:Boolean):Long {
                var sum=0
                val start=System.nanoTime()
                repeat(3){for(frames in cases) sum+=(if(modern)rank(frames,true) else previous(frames,true))?.things?.size?:0}
                assertTrue(sum>0)
                return System.nanoTime()-start
            }
            repeat(2){time(false);time(true)}
            println("9000 video tensor batches prior JNI+objects=${time(false)}ns batched bounded Rust/JNI=${time(true)}ns; excludes decoder/model inference")
        }
    }
}
