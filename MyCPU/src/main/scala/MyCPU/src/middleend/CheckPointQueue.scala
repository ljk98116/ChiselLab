package MyCPU.middleend

import chisel3._
import chisel3.util._
import chisel3.util.experimental.decode._

import org.chipsalliance.cde.config._
import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

// MultiPort Write Single Read Queue
class CheckPointQueue(size: Int)(implicit p: Parameters) extends Module {
    val io = IO(new Bundle {
        val flush = Input(Bool())
        val enq = Input(Vec(p(FETCH_WIDTH), new CheckPointInfo))
        val deq = Output(new CheckPointInfo)
    })

    val queue = Module(new MultiPortQueueNW1R(size, p(FETCH_WIDTH), "CheckPointQueue", new CheckPointInfo))

    val reindex_enq_prefix_sums = WireInit(VecInit(
        Seq.fill(p(FETCH_WIDTH))(0.U(log2Ceil(p(FETCH_WIDTH)).W))
    ))

    val reindexed_enqs = WireInit(VecInit(
        Seq.fill(p(FETCH_WIDTH))(0.U.asTypeOf(new CheckPointInfo))
    ))

    reindex_enq_prefix_sums(0) := 0.U
    for(i <- 1 until p(FETCH_WIDTH)) {
        reindex_enq_prefix_sums(i) := reindex_enq_prefix_sums(i-1) + io.enq(i-1).valid
    }

    for(i <- 0 until p(FETCH_WIDTH)) {
        when(io.enq(i).valid) {
            reindexed_enqs(reindex_enq_prefix_sums(i)) := io.enq(i)
        }
    }
    queue.io.flush := io.flush
    queue.io.enq := reindexed_enqs
    queue.io.enqValid := VecInit(reindexed_enqs.map(_.valid))
    queue.io.deqValid := io.flush

    io.deq.freeRegIdBufferHeads := queue.io.deq.freeRegIdBufferHeads
    io.deq.valid := queue.io.deqReady && io.flush
    io.deq.busyTable := queue.io.deq.busyTable
}