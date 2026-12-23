package MyCPU.frontend

import chisel3._ 
import chisel3.util._ 
import MyCPU.config._ 
import MyCPU.io._ 
import MyCPU.utils._
import org.chipsalliance.cde.config._

// judge head item's mshr rdy and judge use mshr cacheline or origin insts
class InstBuffer(implicit p: Parameters) extends Module {
    val size = p(L1CacheLineLength) * p(FETCH_WIDTH)
    val io = IO(new Bundle {
        val flush = Input(Bool())
        val stall = Input(Bool())
        // from if4
        val if4_pc_i = Input(Vec(p(FETCH_WIDTH), UInt(p(ADDR_WIDTH).W)))
        val if4_inst_i = Input(Vec(p(FETCH_WIDTH), UInt(p(DATA_WIDTH).W)))
        val if4_instValid_i = Input(Vec(p(FETCH_WIDTH), Bool()))
        val if4_branch_result_i = Input(Vec(p(FETCH_WIDTH), new BranchPredInfo))
        val if4_pa_i = Input(new PhysicalAddress)
        val if4_mshr_id_i = Input(UInt(log2Ceil(p(ICacheMSHRNum)).W))
        val if4_mshr_id_valid_i = Input(Bool())
        val if4_icache_hit_i = Input(Bool())
        // to if4
        val canEnq = Output(Bool())
        // icache io
        val if5_mshr_id_valid = Output(Bool())
        val if5_mshr_id   = Output(UInt(log2Ceil(p(ICacheMSHRNum)).W))  
        val if5_refill_pa = Output(new PhysicalAddress) 
        val if5_inst_ready = Input(Bool()) 
        val if5_cacheline = Input(Vec(p(L1CacheLineLength), UInt(p(INST_WIDTH).W)))
        val if5_meta_info = Input(Vec(p(L1CacheLineLength), new ICacheBranchMetaInfo))
        // to middle end 
        val if5_inst_o = Output(Vec(p(FETCH_WIDTH), UInt(p(INST_WIDTH).W)))
        val if5_instValid_o = Output(Vec(p(FETCH_WIDTH), Bool()))
        val if5_branch_result_o = Output(Vec(p(FETCH_WIDTH), new BranchPredInfo))
        val if5_pc_o = Output(Vec(p(FETCH_WIDTH), UInt(p(ADDR_WIDTH).W)))
    })

    val ptrWidth = log2Ceil(size)

    // memory: use a vector of registers for entries
    val inst_buffer_entries = RegInit(VecInit(Seq.fill(size)(0.U.asTypeOf(new InstBufferEntry))))

    val head_ptr = RegInit(0.U(ptrWidth.W))
    val tail_ptr = RegInit(0.U(ptrWidth.W))

    val canEnq = (tail_ptr + 1.U) =/= head_ptr
    val canDeq = head_ptr =/= tail_ptr

    io.canEnq := canEnq

    val enq_valid = canEnq && io.if4_instValid_i.asUInt.orR && !io.flush && !io.stall

    val deq_item = WireInit(0.U.asTypeOf(new InstBufferEntry))
    for(i <- 0 until size) {
        when(i.U === head_ptr) {
            deq_item := inst_buffer_entries(i)
        }
    }

    val deq_valid = 
        canDeq && (deq_item.hit || io.if5_inst_ready) && 
        !io.flush && !io.stall
    
    when(enq_valid) {
        inst_buffer_entries(tail_ptr).pc_vec := io.if4_pc_i
        inst_buffer_entries(tail_ptr).inst_valid_vec := io.if4_instValid_i
        inst_buffer_entries(tail_ptr).inst_vec := io.if4_inst_i
        inst_buffer_entries(tail_ptr).pa := io.if4_pa_i
        inst_buffer_entries(tail_ptr).branch_info := io.if4_branch_result_i
        inst_buffer_entries(tail_ptr).hit := io.if4_icache_hit_i
        inst_buffer_entries(tail_ptr).mshr := io.if4_mshr_id_i
        inst_buffer_entries(tail_ptr).mshr_valid := io.if4_mshr_id_valid_i
        inst_buffer_entries(tail_ptr).offsets := VecInit((0 until p(FETCH_WIDTH)).map(b => 
            io.if4_pc_i(b)(p(L1CacheOffsetBits) + p(FETCH_OFFSET) - 1, p(FETCH_OFFSET))    
        ))
        inst_buffer_entries(tail_ptr).valid := true.B        
    }

    io.if5_mshr_id_valid := inst_buffer_entries(head_ptr).mshr_valid && canDeq && !io.flush && !io.stall
    io.if5_mshr_id := inst_buffer_entries(head_ptr).mshr
    io.if5_refill_pa := inst_buffer_entries(head_ptr).pa

    head_ptr := Mux(
        io.flush, 0.U, head_ptr + deq_valid
    )

    tail_ptr := Mux(
        io.flush, 0.U, tail_ptr + enq_valid
    )

    // to do: choose correct insts and predecode infos
    val deq_item_br_pred_results = WireInit(VecInit(
        Seq.fill(p(FETCH_WIDTH))(0.U.asTypeOf(new BranchPredInfo))
    ))

    for(i <- 0 until p(FETCH_WIDTH)) {
        deq_item_br_pred_results(i):= deq_item.branch_info(i)
        deq_item_br_pred_results(i).isCall := Mux(
            io.if5_inst_ready,
            io.if5_meta_info(i).isCall,
            deq_item.branch_info(i).isCall
        )
        deq_item_br_pred_results(i).isReturn := Mux(
            io.if5_inst_ready,
            io.if5_meta_info(i).isReturn,
            deq_item.branch_info(i).isReturn
        )
        deq_item_br_pred_results(i).isBranch := Mux(
            io.if5_inst_ready,
            io.if5_meta_info(i).asUInt.orR,
            deq_item.branch_info(i).isBranch
        )
        deq_item_br_pred_results(i).isCond := Mux(
            io.if5_inst_ready,
            io.if5_meta_info(i).isConditionalBranch,
            deq_item.branch_info(i).isCond
        )        
    }

    io.if5_pc_o := Mux(deq_valid, deq_item.pc_vec, VecInit(Seq.fill(p(FETCH_WIDTH))(0.U(p(ADDR_WIDTH).W))))
    io.if5_branch_result_o := Mux(
        deq_valid && deq_item.hit, 
        deq_item.branch_info,
        Mux(
            io.if5_inst_ready, 
            deq_item_br_pred_results,
            VecInit(Seq.fill(p(FETCH_WIDTH))(0.U.asTypeOf(new BranchPredInfo)))
        )
    )

    io.if5_instValid_o := Mux(deq_valid, deq_item.inst_valid_vec, VecInit(Seq.fill(p(FETCH_WIDTH))(false.B)))
    io.if5_inst_o := Mux(
        deq_valid && deq_item.hit, 
        deq_item.inst_vec,
        Mux(
            io.if5_inst_ready, 
            VecInit((0 until p(FETCH_WIDTH)).map(i => 
                io.if5_cacheline(deq_item.offsets(i))
            )),
            VecInit(Seq.fill(p(FETCH_WIDTH))(0.U(p(INST_WIDTH).W)))
        )
    )
}
