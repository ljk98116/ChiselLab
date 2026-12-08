package MyCPU.backend

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

class SYSIQ(implicit p: Parameters) extends Module {
    val bankBits = log2Ceil(p(SYS_ALU_NUM))
    val perBankSize = p(SYSIQ_SIZE) / p(SYS_ALU_NUM)
    val ptrWidth = log2Ceil(p(SYSIQ_SIZE))
    val perBankPtrWidth = log2Ceil(perBankSize)
    val wakeUpPortNum = p(ALU_NUM) + p(MULT_NUM) + p(SYS_ALU_NUM)

    val io = IO(new Bundle {
        val flush = Input(Bool())
        val stalls = Input(Vec(p(SYS_ALU_NUM), Bool()))
        val sys_uops = Input(Vec(p(FETCH_WIDTH), new uOp))
        val issue0_stall = Output(Bool())
        val wakeup_signals = Input(Vec(wakeUpPortNum, new WakeUpQueueEntry))
        val busyTableVec = Input(UInt((1 << p(PREG_WIDTH)).W))
        val sysiq_o = Output(Vec(p(SYS_ALU_NUM), new SYSIQEntry))        
    })

    // banks: SYS_ALU_NUM x perBankSize
    val banks = RegInit(VecInit(
        Seq.fill(p(SYS_ALU_NUM))(
            VecInit(Seq.fill(perBankSize)(0.U.asTypeOf(new SYSIQEntry)))
        )
    ))

    val head = RegInit(0.U(ptrWidth.W))
    val tail = RegInit(0.U(ptrWidth.W))
    val count = RegInit(0.U(ptrWidth.W))

    // head/tail stall
    io.issue0_stall := (tail + 1.U) === head 

    val canIssueVec = WireInit(VecInit(
        Seq.fill(p(SYS_ALU_NUM))(false.B)
    ))

    // reindex the enq items
    val reindexed_sys_uops = WireInit(VecInit(
        Seq.fill(p(FETCH_WIDTH))(0.U.asTypeOf(new uOp))
    ))

    val reindex_prefix_sums = WireInit(VecInit(
        Seq.fill(p(FETCH_WIDTH))(0.U(log2Ceil(p(FETCH_WIDTH)).W))
    ))

    reindex_prefix_sums(0) := 0.U
    for(i <- 1 until p(FETCH_WIDTH)) {
        reindex_prefix_sums(i) := reindex_prefix_sums(i-1) + io.sys_uops(i-1).valid
    }

    for(i <- 0 until p(FETCH_WIDTH)) {
        when(io.sys_uops(i).valid) {
            reindexed_sys_uops(reindex_prefix_sums(i)) := io.sys_uops(i)
        }
    }

    // --- Issue logic ---
    for (b <- 0 until p(SYS_ALU_NUM)) {
        val rd_idx = head + b.U
        val headBankId = rd_idx(bankBits - 1, 0)
        val headBankRow = rd_idx(ptrWidth - 1, bankBits)

        val entry = banks(b)(headBankRow)
        
        canIssueVec(b) := 
            entry.valid && (b.U === headBankId) && 
            !((entry.HasRs1 && !entry.rdy1) || (entry.HasRs2 && !entry.rdy2)) && !io.stalls(b) &&
            (rd_idx < tail || (rd_idx >= head && rd_idx < head + count))

        io.sysiq_o(b) := Mux(canIssueVec(b), banks(b)(headBankRow), 0.U.asTypeOf(new SYSIQEntry))
    }       

    val numIssue = PopCount(canIssueVec)
    val numEnqueue = PopCount(io.sys_uops.map(_.valid))

    // --- ALU Wakeup precompute ---
    val aluWakeup_ps1 = Wire(Vec(p(SYSIQ_SIZE), Bool()))
    val aluWakeup_ps2 = Wire(Vec(p(SYSIQ_SIZE), Bool()))

    for(b <- 0 until p(SYS_ALU_NUM)) {
        for(i <- 0 until perBankSize) {
            val wakeUpMask1 = WireInit(VecInit(
                Seq.fill(wakeUpPortNum)(false.B)
            ))
            val wakeUpMask2 = WireInit(VecInit(
                Seq.fill(wakeUpPortNum)(false.B)
            ))  
            wakeUpMask1 := VecInit(io.wakeup_signals.map(a => a.HasRd && (a.pd === banks(b)(i).ps1)))
            wakeUpMask2 := VecInit(io.wakeup_signals.map(a => a.HasRd && (a.pd === banks(b)(i).ps2)))
            aluWakeup_ps1(b * perBankSize + i) := wakeUpMask1.reduce(_||_)
            aluWakeup_ps2(b * perBankSize + i) := wakeUpMask2.reduce(_||_)        
        }
    }

    val enq_valid_mask = WireInit(0.U(p(SYSIQ_SIZE).W))
    val deq_valid_mask = WireInit(0.U(p(SYSIQ_SIZE).W))

    enq_valid_mask := (0 until p(FETCH_WIDTH)).map(
        i => reindexed_sys_uops(i).valid << (tail + i.U)
    ).reduce(_|_)

    deq_valid_mask := (0 until p(SYS_ALU_NUM)).map(
        i => canIssueVec(i) << (head + i.U)
    ).reduce(_|_)

    // --- Enqueue logic ---
    for (w <- 0 until p(FETCH_WIDTH)) {
        when(reindexed_sys_uops(w).valid && !io.issue0_stall) {
            val idx = tail + w.U
            val b = idx(bankBits - 1, 0)
            val row = idx(ptrWidth - 1, bankBits)

            // update fields
            banks(b)(row).HasRd := reindexed_sys_uops(w).HasRd
            banks(b)(row).HasRs1 := reindexed_sys_uops(w).HasRs1
            banks(b)(row).HasRs2 := reindexed_sys_uops(w).HasRs2
            
            banks(b)(row).branchPredInfo := reindexed_sys_uops(w).branchPredInfo
            banks(b)(row).funct3 := reindexed_sys_uops(w).funct3
            banks(b)(row).funct7 := reindexed_sys_uops(w).funct7
            banks(b)(row).imm := reindexed_sys_uops(w).imm
            banks(b)(row).old_pd := reindexed_sys_uops(w).old_pd
            banks(b)(row).opcode := reindexed_sys_uops(w).opcode
            banks(b)(row).pc := reindexed_sys_uops(w).pc
            banks(b)(row).pd := reindexed_sys_uops(w).pd
            banks(b)(row).ps1 := reindexed_sys_uops(w).ps1
            banks(b)(row).ps2 := reindexed_sys_uops(w).ps2
            banks(b)(row).rd := reindexed_sys_uops(w).rd
            banks(b)(row).rs1 := reindexed_sys_uops(w).rs1
            banks(b)(row).rs2 := reindexed_sys_uops(w).rs2
            banks(b)(row).robLoc := reindexed_sys_uops(w).rob_loc
            banks(b)(row).FTQId := reindexed_sys_uops(w).FTQId
        }

    }

    // --- Update existing entries ---
    for (b <- 0 until p(SYS_ALU_NUM)) {
        for (i <- 0 until perBankSize) {
            // Skip newly enqueued entries
            when(!deq_valid_mask(b * perBankSize + i) && banks(b)(i).valid) {
                banks(b)(i).rdy1 := banks(b)(i).rdy1 || 
                    !io.busyTableVec(banks(b)(i).ps1) || 
                    aluWakeup_ps1((b * perBankSize + i).U)
                banks(b)(i).rdy2 := banks(b)(i).rdy2 || 
                    !io.busyTableVec(banks(b)(i).ps2) || 
                    aluWakeup_ps2((b * perBankSize + i).U)
            }
            .otherwise {
                banks(b)(i).rdy1 := false.B
                banks(b)(i).rdy2 := false.B
            }
            // enq valid mask and deq valid mask
            banks(b)(i).valid := (banks(b)(i).valid || enq_valid_mask(b * perBankSize + i)) && 
                !deq_valid_mask(b * perBankSize + i)
        }
    }    

    head := Mux(io.flush, 0.U, Mux(count >= numIssue, head + numIssue, head + count))
    tail := Mux(io.flush, 0.U, Mux(count + PopCount(io.sys_uops.map(_.valid)) < p(SYSIQ_SIZE).U, tail + PopCount(io.sys_uops.map(_.valid)), tail))
    count := Mux(io.flush, 0.U, Mux(count + PopCount(io.sys_uops.map(_.valid)) < p(SYSIQ_SIZE).U, count + PopCount(io.sys_uops.map(_.valid)) - numIssue, count - numIssue))
}