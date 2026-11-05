package MyCPU.cache

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

class ICacheMSHRQueue(size: Int)(implicit p: Parameters) extends Module {
    require(size >= 2, "size must be >= 2, otherwise mshr_id is zero-width")
    require(isPow2(size), "size must be power of 2 for pointer wrap-around")

    val idxWidth = log2Ceil(size)
    val cntWidth = log2Ceil(size) + 1

    val io = IO(new Bundle {
        val enq           = Input(new CacheRefillReq)
        val mshr_id       = Output(UInt(idxWidth.W))
        val mshr_id_valid = Output(Bool())
        val deq_ready     = Input(Bool())
        val deq           = Output(new ICacheMSHREntry)
        val enq_ready     = Output(Bool())
    })

    val mshr_queue = RegInit(VecInit(
        Seq.fill(size)(0.U.asTypeOf(new ICacheMSHREntry))
    ))
    val head_ptr = RegInit(0.U(idxWidth.W))
    val tail_ptr = RegInit(0.U(idxWidth.W))
    val count    = RegInit(0.U(cntWidth.W))

    val not_full  = count =/= size.U
    val not_empty = count =/= 0.U

    // ---------------- merge 检测 ----------------
    val merge_vec = VecInit((0 until size).map(i =>
        mshr_queue(i).valid && (
            mshr_queue(i).paddr.bits(mshr_queue(i).paddr.getWidth - 1, 12) === 
            io.enq.pa.bits(io.enq.pa.getWidth - 1, 12)
        )
    ))
    val can_merge   = merge_vec.asUInt.orR
    val merge_id    = PriorityEncoder(merge_vec)

    // ---------------- 入队条件 ----------------
    // merge 时不占新 entry，队列满也能接收
    val enq_fire = io.enq.valid && (not_full || can_merge)
    val do_enq   = enq_fire && !can_merge          // 真正分配新 entry
    val do_deq   = io.deq_ready && not_empty

    // ---------------- 输出 ----------------
    io.enq_ready := enq_fire || !io.enq.valid      // 标准 ready 语义
    // 注意：上面写法的含义是"有请求时看能否接收，没请求时默认 ready"
    // 更简单的写法：io.enq_ready := not_full || can_merge
    // 这里保留"无请求时 ready"以便上游随时可以发

    io.mshr_id       := Mux(can_merge, merge_id, tail_ptr)
    io.mshr_id_valid := enq_fire                    // merge 时也有效（复用旧 id）
    // 如果你确实想要"merge 时不分配新 id"，改成：
    // io.mshr_id_valid := do_enq

    // ---------------- 入队 ----------------
    when(do_enq) {
        mshr_queue(tail_ptr).paddr   := io.enq.pa
        mshr_queue(tail_ptr).valid   := true.B
        mshr_queue(tail_ptr).mshr_id := tail_ptr
        tail_ptr := tail_ptr + 1.U
    }

    // ---------------- 出队 ----------------
    when(do_deq) {
        mshr_queue(head_ptr).valid := false.B
        head_ptr := head_ptr + 1.U
    }

    // ---------------- count ----------------
    when(do_enq && !do_deq) {
        count := count + 1.U
    }.elsewhen(!do_enq && do_deq) {
        count := count - 1.U
    }

    // ---------------- deq 数据 ----------------
    io.deq := mshr_queue(head_ptr)
}