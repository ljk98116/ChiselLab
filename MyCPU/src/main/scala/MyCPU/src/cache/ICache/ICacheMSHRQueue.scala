package MyCPU.cache

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

// use refill req to update rdy status
class ICacheMSHRQueue(size: Int)(implicit p: Parameters) extends Module {
    require(size >= 2, "size must be >= 2, otherwise mshr_id is zero-width")
    require(isPow2(size), "size must be power of 2 for pointer wrap-around")

    val idxWidth = log2Ceil(size)
    val cntWidth = log2Ceil(size) + 1

    val io = IO(new Bundle {
        val flush         = Input(Bool())
        val enq           = Input(new CacheRefillReq)
        val if5_mshr_id_valid = Input(Bool())
        val if5_mshr_id   = Input(UInt(idxWidth.W))
        val if5_inst_ready = Output(Bool())
        val icache_refill_valid = Input(Bool())
        val icache_refill_data = Input(Vec(p(L1CacheLineLength), UInt(p(INST_WIDTH).W)))
        val icache_refill_mshr_id = Input(UInt(idxWidth.W))
        val icache_refill_pa = Input(new PhysicalAddress)
        val icache_meta_info = Input(Vec(p(L1CacheLineLength), new ICacheBranchMetaInfo))
        val mshr_id       = Output(UInt(idxWidth.W))
        val mshr_id_valid = Output(Bool())
        val deq_ready     = Input(Bool())
        val deq           = Output(new ICacheMSHREntry)
        val enq_ready     = Output(Bool())
        val if5_cacheline = Output(Vec(p(L1CacheLineLength), UInt(p(INST_WIDTH).W)))
        val if5_meta_info = Output(Vec(p(L1CacheLineLength), new ICacheBranchMetaInfo))
    })

    val mshr_queue = RegInit(VecInit(
        Seq.fill(size)(0.U.asTypeOf(new ICacheMSHREntry))
    ))

    val mshr_rdy_table = RegInit(VecInit(
        Seq.fill(size)(false.B)
    ))

    val mshr_cnt_table = RegInit(VecInit(
        Seq.fill(size)(0.U(p(L1CacheOffsetBits).W))
    ))

    val mshr_data_table = RegInit(VecInit(
        Seq.fill(size)(
            VecInit(Seq.fill(p(L1CacheLineLength))(0.U(p(INST_WIDTH).W)))
        )
    ))

    val mshr_metainfo_table = RegInit(VecInit(
        Seq.fill(size)(VecInit(Seq.fill(p(L1CacheLineLength))(0.U.asTypeOf(new ICacheBranchMetaInfo))))
    ))

    val head_ptr = RegInit(0.U(idxWidth.W))
    val tail_ptr = RegInit(0.U(idxWidth.W))
    // used for refiller to access memory
    val deq_head_ptr = RegInit(0.U(idxWidth.W))

    // ---------------- merge 检测 ----------------
    val merge_vec = VecInit((0 until size).map(i =>
        mshr_queue(i).valid && (
            mshr_queue(i).paddr.bits(mshr_queue(i).paddr.getWidth - 1, p(FETCH_OFFSET) + p(L1CacheOffsetBits)) === 
            io.enq.pa.bits(io.enq.pa.getWidth - 1, p(FETCH_OFFSET) + p(L1CacheOffsetBits))
        ) &&  
        (
            (head_ptr < tail_ptr && i.U >= head_ptr && i.U < tail_ptr) || 
            (head_ptr > tail_ptr && (i.U >= head_ptr || i.U < tail_ptr))
        )
    ))
    val can_merge   = merge_vec.asUInt.orR
    val merge_id    = PriorityEncoder(merge_vec)

    // ---------------- 入队条件 ----------------
    // merge 时不占新 entry，队列满也能接收
    val enq_fire = io.enq.valid && ((tail_ptr + 1.U =/= head_ptr) || can_merge)
    val do_enq   = enq_fire && !can_merge          // 真正分配新 entry
    // real release of mshr entry
    val do_deq   = io.deq_ready && 
        (head_ptr =/= tail_ptr) && 
        (mshr_cnt_table(head_ptr) === 0.U)

    // ---------------- 输出 ----------------
    io.enq_ready := enq_fire || !io.enq.valid      // 标准 ready 语义
    // 注意：上面写法的含义是"有请求时看能否接收，没请求时默认 ready"
    // 更简单的写法：io.enq_ready := not_full || can_merge
    // 这里保留"无请求时 ready"以便上游随时可以发

    io.mshr_id       := Mux(can_merge, merge_id, tail_ptr)
    io.mshr_id_valid := enq_fire                    // merge 时也有效（复用旧 id）
    // 如果你确实想要"merge 时不分配新 id"，改成：
    // io.mshr_id_valid := do_enq

    when(can_merge) {
        mshr_cnt_table(merge_id) := mshr_cnt_table(merge_id) + 1.U
    }

    // ---------------- 入队 ----------------
    when(io.flush) {
        tail_ptr := 0.U
        for(i <- 0 until size) {
            mshr_queue(tail_ptr).paddr   := 0.U.asTypeOf(new PhysicalAddress)
            mshr_queue(tail_ptr).valid   := false.B
            mshr_queue(tail_ptr).mshr_id := 0.U           
        }
    }
    .elsewhen(do_enq) {
        mshr_queue(tail_ptr).paddr   := io.enq.pa
        mshr_queue(tail_ptr).valid   := true.B
        mshr_queue(tail_ptr).mshr_id := tail_ptr

        tail_ptr := tail_ptr + 1.U

        mshr_rdy_table(tail_ptr) := false.B
        mshr_cnt_table(tail_ptr) := 0.U
    }

    when(io.if5_mshr_id_valid && io.if5_mshr_id === head_ptr && mshr_rdy_table(head_ptr) && mshr_cnt_table(head_ptr) =/= 0.U) {
        mshr_cnt_table(head_ptr) := mshr_cnt_table(head_ptr) - 1.U
    }

    // ---------------- 出队 ----------------
    // all related mshr req are solved, use icache then
    when(io.flush) {
        head_ptr := 0.U
    }
    .elsewhen(do_deq) {
        head_ptr := head_ptr + 1.U
    }

    when(io.icache_refill_valid) {
        mshr_data_table(io.icache_refill_mshr_id) := io.icache_refill_data
        mshr_metainfo_table(io.icache_refill_mshr_id) := io.icache_meta_info
        // cacheline ready
        mshr_rdy_table(io.icache_refill_mshr_id) := 
            io.icache_refill_pa.bits === mshr_queue(io.icache_refill_mshr_id).paddr.bits
    }

    when(io.flush) {
        deq_head_ptr := 0.U
    }
    .elsewhen(io.deq_ready && deq_head_ptr =/= tail_ptr && !io.flush) {
        deq_head_ptr := deq_head_ptr + 1.U
    }

    // ---------------- deq 数据 ----------------
    // used for refiller do refill
    io.deq := Mux(deq_head_ptr =/= tail_ptr, mshr_queue(deq_head_ptr), 0.U.asTypeOf(new ICacheMSHREntry))

    // used for access refilled cacheline
    io.if5_cacheline := mshr_data_table(io.if5_mshr_id)
    io.if5_inst_ready := 
        io.if5_mshr_id_valid && 
        mshr_rdy_table(io.if5_mshr_id) && 
        head_ptr =/= tail_ptr

    io.if5_meta_info := mshr_metainfo_table(io.if5_mshr_id)
}