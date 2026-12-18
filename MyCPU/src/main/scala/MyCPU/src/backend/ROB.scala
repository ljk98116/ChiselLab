package MyCPU.backend

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

// dispatch1 enq 
// use rdy/valid as regs
// rob full will stall at rename1
// rob empty, not commit
// real rob not save results
// commit0: judge if all rdy and rob can deq, may increase head
// commit1: judge if rob can deq, may increase head, when commit0 not increase but commit1 increase
// invalidate next uops avoid commit repeatedly
class ROB(implicit p: Parameters) extends Module {
    val bankNum = p(FETCH_WIDTH)
    val bankBits = log2Ceil(bankNum)

    val io = IO(new Bundle {
        val dispatch1_uops = Input(Vec(p(FETCH_WIDTH), new uOp))
        val inorder_locs = Output(Vec(p(FETCH_WIDTH), UInt(p(ROBID_WIDTH).W)))
        // from CDB
        val aluResult = Input(Vec(p(ALU_NUM), new ALUResult))
        val lduResult = Input(Vec(p(LDU_NUM), new LDUResult))
        val sysResult = Input(Vec(p(SYS_ALU_NUM), new SysResult))
        val multResult = Input(Vec(p(MULT_NUM), new ALUResult))
        val divResult = Input(Vec(p(DIV_NUM), new ALUResult))
        val remResult = Input(Vec(p(DIV_NUM), new ALUResult))

        val alu_stalls = Output(Vec(p(ALU_NUM), Bool()))
        val ldu_stalls = Output(Vec(p(LDU_NUM), Bool()))
        val sys_stalls = Output(Vec(p(SYS_ALU_NUM), Bool()))
        val mult_stalls = Output(Vec(p(MULT_NUM), Bool()))
        val div_stalls = Output(Vec(p(DIV_NUM), Bool()))
        val rem_stalls = Output(Vec(p(DIV_NUM), Bool()))  

        val robHeadPtr = Output(UInt(p(ROBID_WIDTH).W))
        val robTailPtr = Output(UInt(p(ROBID_WIDTH).W))

        val loadQueueRobEnable = Output(Vec(p(FETCH_WIDTH), new LoadQueueEnable))
        val storeQueueRobEnable = Output(Vec(p(FETCH_WIDTH), new StoreQueueEnable))

        val commit1_load_raw_harvards_i = Input(Vec(p(LDU_NUM), new LoadRAWHarvardInfo)) // commit1 get
        val commit2_load_raw_harvards = DecoupledIO(new LoadRAWHarvardInfo)
        val commit_redirect = DecoupledIO(new CommitUpdateInfo)
        val commit2_has_checkpoint = Output(Bool())
        
        val rat_commit_update = Output(Vec(p(FETCH_WIDTH), new RATCommitWriteReq))

        // to FTQ, release items and do BPU training,when this signal ready means BPU training done
        val ftq_release_reqs = DecoupledIO(Vec(p(FETCH_WIDTH), new FTQReleaseReq))

        // recycle free preg id to freeRegIdBuffer
        val freeRegIdBufferUpdate = DecoupledIO(Vec(p(FETCH_WIDTH), new FreeRegIdBufferWriteReq))
        val freeRobIdBufferUpdate = Output(Vec(p(FETCH_WIDTH), new ROBFreeIdWriteReq))
    })

    val robWbQueue = Module(new ROBWbQueue(32))
    val size = 1 << p(ROBID_WIDTH)
    val perBankSize = size / p(FETCH_WIDTH)
    val ptrWidth = log2Ceil(perBankSize)

    val normal::rollback::Nil = Enum(2)
    val robState = RegInit(normal)
    val nextRobState = WireInit(normal)

    val headPtr = RegInit(0.U(ptrWidth.W))
    val tailPtr = RegInit(0.U(ptrWidth.W))

    val commit1_flush = WireInit(false.B)

    val commit1_stall = WireInit(false.B)
    val commit2_stall = WireInit(false.B)

    val robBanks = Seq.tabulate(p(FETCH_WIDTH))(
        b => Module(new SRAMImpl(perBankSize, ptrWidth, new uOp, "robBank_" + b.toString))
    )

    val flushPCBanks = Seq.tabulate(p(FETCH_WIDTH))(
        b => Module(new SRAMImpl(perBankSize, ptrWidth, UInt(p(ADDR_WIDTH).W), "flushPCBank_" + b.toString))
    )

    val resultBanks = Seq.tabulate(p(FETCH_WIDTH))(
        b => Module(new SRAMImpl(perBankSize, ptrWidth, UInt(p(DATA_WIDTH).W), "resultBank_" + b.toString))
    )

    val rdyBanks = Seq.tabulate(p(FETCH_WIDTH))(
        b => RegInit(0.U(perBankSize.W))
    )

    val hasExceptionBanks = Seq.tabulate(p(FETCH_WIDTH))(
        b => RegInit(0.U(perBankSize.W))
    )

    val IsLoadBanks = Seq.tabulate(p(FETCH_WIDTH))(
        b => RegInit(0.U(perBankSize.W))
    )

    val IsStoreBanks = Seq.tabulate(p(FETCH_WIDTH))(
        b => RegInit(0.U(perBankSize.W))
    )

    robWbQueue.io.flush := io.commit_redirect.bits.flush

    robWbQueue.io.aluResult := VecInit((0 until p(ALU_NUM)).map(i =>
        PipeReg(io.aluResult(i), io.alu_stalls(i), io.commit_redirect.bits.flush)    
    ))

    robWbQueue.io.lduResult := VecInit((0 until p(LDU_NUM)).map(i => 
        PipeReg(io.lduResult(i), io.ldu_stalls(i), io.commit_redirect.bits.flush)    
    ))

    robWbQueue.io.sysResult := VecInit((0 until p(SYS_ALU_NUM)).map(i => 
        PipeReg(io.sysResult(i), io.sys_stalls(i), io.commit_redirect.bits.flush)    
    ))

    robWbQueue.io.multResult := VecInit((0 until p(MULT_NUM)).map(i => 
        PipeReg(io.multResult(i), io.mult_stalls(i), io.commit_redirect.bits.flush)    
    ))
    
    robWbQueue.io.divResult := VecInit((0 until p(DIV_NUM)).map(i => 
        PipeReg(io.divResult(i), io.div_stalls(i), io.commit_redirect.bits.flush)    
    ))

    robWbQueue.io.remResult := VecInit((0 until p(DIV_NUM)).map(i => 
        PipeReg(io.remResult(i), io.rem_stalls(i), io.commit_redirect.bits.flush)    
    ))

    io.alu_stalls := robWbQueue.io.alu_stalls
    io.ldu_stalls := robWbQueue.io.ldu_stalls
    io.sys_stalls := robWbQueue.io.sys_stalls
    io.mult_stalls := robWbQueue.io.mult_stalls
    io.div_stalls := robWbQueue.io.div_stalls
    io.rem_stalls := robWbQueue.io.rem_stalls

    for(b <- 0 until p(FETCH_WIDTH)) {
        val rdyBankRow = robWbQueue.io.rdyUpdateInfos(b).robLoc(p(ROBID_WIDTH) - 1, bankBits)
        val flushPCBankRow = robWbQueue.io.flushPCUpdateInfos(b).robLoc(p(ROBID_WIDTH) - 1, bankBits)
        val hasPredErrBankRow = robWbQueue.io.hasPredErrUpdateInfos(b).robLoc(p(ROBID_WIDTH) - 1, bankBits)
        val resultBankRow = robWbQueue.io.resultUpdateInfos(b).robLoc(p(ROBID_WIDTH) - 1, bankBits)
        val exceptionBankRow = robWbQueue.io.exceptionUpdateInfos(b).robLoc(p(ROBID_WIDTH) - 1, bankBits)

        val enqBankRow = io.dispatch1_uops(b).rob_loc(p(ROBID_WIDTH) - 1, bankBits)
        val enqValid = io.dispatch1_uops.map(_.valid).reduce(_||_)

        when(enqValid) {
            rdyBanks(b) := (rdyBanks(b) | 
                ((robWbQueue.io.rdyUpdateInfos(b).valid && robWbQueue.io.rdyUpdateInfos(b).rdy) << rdyBankRow)) &
                ~(enqValid << enqBankRow)
            hasExceptionBanks(b) := (hasExceptionBanks(b) | (
                    (robWbQueue.io.hasPredErrUpdateInfos(b).valid && 
                        robWbQueue.io.hasPredErrUpdateInfos(b).hasPredErr) << hasPredErrBankRow
                )) & ~(enqValid << enqBankRow)
        }
        .otherwise {
            rdyBanks(b) := rdyBanks(b) | 
                ((robWbQueue.io.rdyUpdateInfos(b).valid && robWbQueue.io.rdyUpdateInfos(b).rdy) << rdyBankRow)
            hasExceptionBanks(b) := hasExceptionBanks(b) | (
                    (robWbQueue.io.hasPredErrUpdateInfos(b).valid && 
                        robWbQueue.io.hasPredErrUpdateInfos(b).hasPredErr) << hasPredErrBankRow
                )            
        }
        
        flushPCBanks(b).io.wen := robWbQueue.io.flushPCUpdateInfos(b).valid
        flushPCBanks(b).io.waddr := flushPCBankRow
        flushPCBanks(b).io.wdata := robWbQueue.io.flushPCUpdateInfos(b).flush_pc
        flushPCBanks(b).io.mask := ~(0.U)(p(ADDR_WIDTH).W)

        resultBanks(b).io.wen := robWbQueue.io.resultUpdateInfos(b).valid
        resultBanks(b).io.waddr := resultBankRow
        resultBanks(b).io.wdata := robWbQueue.io.resultUpdateInfos(b).result
        resultBanks(b).io.mask := ~(0.U)(p(ADDR_WIDTH).W)        
    }

    // stage0: headPtr/tailPtr/robState change
    val commit0_redirect = WireInit(false.B)
    // get redirect
    val commit0_rdys = VecInit((0 until p(FETCH_WIDTH)).map(b => 
        Mux(commit1_flush, false.B, rdyBanks(b)(headPtr))
    ))

    val commit0_hasExceptions = VecInit((0 until p(FETCH_WIDTH)).map(b =>
        Mux(commit1_flush, false.B, hasExceptionBanks(b)(headPtr))
    ))

    for(b <- 0 until p(FETCH_WIDTH)) {
        flushPCBanks(b).io.raddr := headPtr
        resultBanks(b).io.raddr := headPtr
        robBanks(b).io.raddr := headPtr

        flushPCBanks(b).io.en := !(reset.asBool)
        resultBanks(b).io.en := !(reset.asBool)
        robBanks(b).io.en := !(reset.asBool)
    }

    val commit0_allow_commit = 
        (headPtr =/= tailPtr) && // rob not empty
        robState === normal && // robState is normal
        !commit1_flush

    commit0_redirect := commit0_hasExceptions.asUInt.orR && commit0_allow_commit && !commit1_flush

    val ftq_release_rdy = RegInit(false.B)
    val load_raw_harvard_rdy = RegInit(false.B)
    val commit_redirect_rdy = RegInit(false.B)

    when(robState === rollback) {
        ftq_release_rdy := ftq_release_rdy | io.ftq_release_reqs.ready
        load_raw_harvard_rdy := load_raw_harvard_rdy | io.commit2_load_raw_harvards.ready
        commit_redirect_rdy := commit_redirect_rdy | io.commit_redirect.ready
    }
    .otherwise {
        ftq_release_rdy := false.B
        load_raw_harvard_rdy := false.B
        commit_redirect_rdy := false.B       
    }

    // robPtrs io
    io.robHeadPtr := headPtr
    io.robTailPtr := tailPtr

    io.inorder_locs := VecInit((0 until p(FETCH_WIDTH)).map(b =>
        Cat(tailPtr(ptrWidth - 1, 0), b.U(bankBits.W))
    ))

    // update IsLoad/Store banks
    for(b <- 0 until p(FETCH_WIDTH)) {
        // enq item is false
        when(io.dispatch1_uops(b).valid) {
            IsLoadBanks(b) := IsLoadBanks(b) | ((io.dispatch1_uops(b).opcode === OpcodeVal.LB).asUInt << io.inorder_locs(b)(p(ROBID_WIDTH) - 1, bankBits))
            IsStoreBanks(b) := IsStoreBanks(b) | ((io.dispatch1_uops(b).opcode === OpcodeVal.SB).asUInt << io.inorder_locs(b)(p(ROBID_WIDTH) - 1, bankBits))
        }
    }
    
    for(i <- 0 until p(FETCH_WIDTH)) {
        io.loadQueueRobEnable(i).valid := IsLoadBanks(i)(headPtr)
        io.storeQueueRobEnable(i).valid := IsStoreBanks(i)(headPtr)

        io.loadQueueRobEnable(i).robLoc := Cat(headPtr, i.U(bankBits.W))
        io.storeQueueRobEnable(i).robLoc := Cat(headPtr, i.U(bankBits.W))
    }

    // stage1: rob read headptr, carry the robState, deal with csr insts
    val commit1_robState = RegNext(robState)

    val commit1_uops = VecInit((0 until p(FETCH_WIDTH)).map(b => {
        robBanks(b).io.rdata.asTypeOf(new uOp)
        //last cycle triggered invalidate, clear current uOps
    }))

    val commit1_flushPCs = VecInit((0 until p(FETCH_WIDTH)).map(b => {
        flushPCBanks(b).io.rdata
    }))
    val commit1_results = VecInit((0 until p(FETCH_WIDTH)).map(b => 
        resultBanks(b).io.rdata    
    ))

    val commit1_hasExceptions = WireInit(VecInit(
        Seq.fill(p(FETCH_WIDTH))(false.B)
    ))

    commit1_hasExceptions :=  
        RegNext(commit0_hasExceptions)

    val commit1_redirect = WireInit(false.B)
    commit1_redirect := RegNext(commit0_redirect)

    val commit1_allow_commit = WireInit(false.B)
    commit1_allow_commit := RegNext(commit0_allow_commit)

    // get exception flags and exception Idx
    val commit1_exceptionIdx = PriorityEncoder(commit1_hasExceptions)
    val commit1_hasExceptionor = commit1_hasExceptions.asUInt.orR

    // TO DO: get minIdx of exceptions occured
    val commit1_minRedirectIdx = commit1_exceptionIdx
    val commit1_rdys = RegNext(commit0_rdys)
    val commit1_rdys_o = WireInit(VecInit(
        Seq.fill(p(FETCH_WIDTH))(false.B)
    ))

    commit1_rdys_o := 
        VecInit((0 until p(FETCH_WIDTH)).map(b => commit1_rdys(b) || !commit1_uops(b).valid))
    
    val commit1_allow_commit_o = WireInit(false.B)

    // change robState
    when(
        (
            robState === rollback &&
            !(
                ftq_release_rdy && 
                load_raw_harvard_rdy &&
                commit_redirect_rdy
            )
        ) || // to do: add branch reset not ready cond
        (commit1_redirect && robState === normal) // robstate is normal and can commit, but need redirect
    ) {
        nextRobState := rollback
    }.elsewhen(
        (
            robState === rollback && 
            ftq_release_rdy && 
            load_raw_harvard_rdy &&
            commit_redirect_rdy
        ) || // to do: add branch reset ready cond
        (robState === normal && !commit1_redirect) // robState is normal and no redirect here
    ) {
        nextRobState := normal
    }
    
    robState := nextRobState

    commit1_allow_commit_o := 
        commit1_allow_commit && // rob not empty and robState is Normal
        (
            Cat((0 until p(FETCH_WIDTH)).map(
                i => commit1_rdys_o(i)
            ).reverse).andR || // all items ready or prev ready items 
            Cat((0 until p(FETCH_WIDTH)).map(
                i => (commit1_rdys_o(i) && commit1_hasExceptions(i))
            ).reverse).orR            
        )

    // last cycle judge head not increase but this cycle can increase, 
    // not invalidate this cycle but invalidate next cycle or no invalidate
    commit1_flush := 
        commit1_rdys.asUInt.orR && commit1_allow_commit && !commit1_allow_commit_o

    // stage2: rob inst commit or rollback, change stage0 robState
    // do inst commit and next rob state judge here
    val commit2_flush = RegNext(commit1_flush)
    val commit2_robState = RegNext(robState)
    
    val commit2_uops = RegNext(commit1_uops)
    val commit2_flushPCs = RegNext(commit1_flushPCs)
    val commit2_results = RegNext(commit1_results)
    val commit2_hasException = RegNext(commit1_hasExceptionor)
    val commit2_exceptionIdx = RegNext(commit1_exceptionIdx)
    val commit2_allow_commit = RegNext(commit1_allow_commit_o)
    val commit2_redirect = RegNext(commit1_redirect)
    val commit2_minRedirectIdx = RegNext(commit1_minRedirectIdx)
    val commit2_load_raw_harvards = RegNext(io.commit1_load_raw_harvards_i)
    val last_has_redirect = RegNext(commit2_redirect)
    val commit2_valid = commit2_uops.map(_.valid).reduce(_||_) && !commit2_flush && !last_has_redirect
    val commit2_hasExceptions = RegNext(commit1_hasExceptions)

    // generate full redirect msg
    io.commit_redirect.valid := commit2_redirect && commit2_valid
    io.commit_redirect.bits.flush := commit2_redirect && commit2_valid
    io.commit_redirect.bits.flush_pc := 0.U
    io.commit_redirect.bits.rasTopPtr := 
        commit2_uops(commit2_minRedirectIdx).branchPredInfo.rasTopPtr
    io.commit_redirect.bits.isCall := 
        commit2_uops(commit2_minRedirectIdx).branchPredInfo.isCall
    io.commit_redirect.bits.isReturn := 
        commit2_uops(commit2_minRedirectIdx).branchPredInfo.isReturn

    // TO DO: get minIdx of exceptions occured
    when(commit2_minRedirectIdx === commit2_exceptionIdx) {
        io.commit_redirect.bits.flush_pc := 
            commit2_flushPCs(commit2_minRedirectIdx)
    }
    io.commit_redirect.bits.pc := commit2_uops(commit2_minRedirectIdx).pc
    io.commit_redirect.bits.redirectIdx := commit2_minRedirectIdx

    val load_raw_harvard_valids = VecInit((0 until p(LDU_NUM)).map(i =>
        commit2_load_raw_harvards(i).valid && commit2_valid
    ))

    val load_raw_harvard_minIdx = PriorityEncoder(load_raw_harvard_valids)
    val has_load_raw_harvard = load_raw_harvard_valids.asUInt.orR

    io.commit2_load_raw_harvards.valid := has_load_raw_harvard && commit2_valid
    io.commit2_load_raw_harvards.bits.valid := has_load_raw_harvard && commit2_valid
    io.commit2_load_raw_harvards.bits.loadPC := commit2_load_raw_harvards(load_raw_harvard_minIdx).loadPC
    io.commit2_load_raw_harvards.bits.storePC := commit2_load_raw_harvards(load_raw_harvard_minIdx).storePC
    io.commit2_load_raw_harvards.bits.ldRobLoc := commit2_load_raw_harvards(load_raw_harvard_minIdx).ldRobLoc

    for(i <- 0 until p(FETCH_WIDTH)) {
        io.rat_commit_update(i).areg := commit2_uops(i).rd
        io.rat_commit_update(i).preg := commit2_uops(i).pd
        io.rat_commit_update(i).valid := 
            commit2_uops(i).HasRd && commit2_allow_commit && commit2_valid &&
            (!commit2_redirect || (
                commit2_redirect && commit2_minRedirectIdx >= i.U && 
                io.commit_redirect.bits.flush_pc =/= commit2_uops(i).pc // valid itself
            ))            

        io.freeRegIdBufferUpdate.bits(i).preg := commit2_uops(i).old_pd
        io.freeRegIdBufferUpdate.bits(i).valid := 
            commit2_uops(i).HasOldPd && commit2_uops(i).HasRd && commit2_allow_commit && commit2_valid &&
            (!commit2_redirect || (
                commit2_redirect && commit2_minRedirectIdx >= i.U && 
                io.commit_redirect.bits.flush_pc =/= commit2_uops(i).pc // valid itself
            ))

        io.freeRobIdBufferUpdate(i).robId := commit2_uops(i).rob_id
        io.freeRobIdBufferUpdate(i).valid := 
            commit2_uops(i).valid && commit2_allow_commit && !commit2_redirect
    }

    io.freeRegIdBufferUpdate.valid := Cat((0 until p(FETCH_WIDTH)).map(
        i => io.freeRegIdBufferUpdate.bits(i).valid
    )).orR

    // commit allowed or rollback not over
    // commit0 can deq and have ready => pred head += 1

    // commit1 find deq can not deq[commit1_allow_commit_o = 0], head -= 1 and invalidate next cycle
    // commit1 find deq can deq[commit1_allow_commit_o = 1], head keeps
    when(commit2_redirect) {
        headPtr := 0.U
    }
    .elsewhen(
        !commit1_allow_commit_o && commit1_allow_commit && commit1_rdys.asUInt.orR
    ) {
        headPtr := headPtr - 1.U
    }
    .elsewhen(
        commit0_allow_commit && commit0_rdys.asUInt.orR // current can deq 
    ) {
        headPtr := headPtr + 1.U
    }

    val dispatch1_uop_valids = VecInit(io.dispatch1_uops.map(_.valid))
    val canEnq = (tailPtr + 1.U) =/= headPtr

    when(commit2_redirect) {
        tailPtr := 0.U
    }.elsewhen(dispatch1_uop_valids.asUInt.orR && canEnq && robState === normal) {
        tailPtr := tailPtr + 1.U    
    }

    // enq
    for(i <- 0 until bankNum) {
        robBanks(i).io.en := !(reset.asBool)
        robBanks(i).io.wen := canEnq && robState === normal && io.dispatch1_uops.map(_.valid).reduce(_||_)
        robBanks(i).io.waddr := 0.U
        robBanks(i).io.wdata := 0.U
        robBanks(i).io.mask := ~(0.U)(io.dispatch1_uops(i).getWidth.W) 

        when(io.dispatch1_uops(i).valid && canEnq && robState === normal) {
            robBanks(i).io.waddr := tailPtr
            robBanks(i).io.wdata := io.dispatch1_uops(i).asUInt
            robBanks(i).io.mask := ~(0.U)(io.dispatch1_uops(i).getWidth.W)           
        }
    }

    io.ftq_release_reqs.valid := commit2_allow_commit && commit2_valid &&
        Cat((0 until p(FETCH_WIDTH)).map(i => commit2_uops(i).branchPredInfo.isBranch)).orR
    
    for(i <- 0 until p(FETCH_WIDTH)) {
        io.ftq_release_reqs.bits(i).valid := commit2_uops(i).valid && commit2_uops(i).branchPredInfo.isBranch
        io.ftq_release_reqs.bits(i).FTQId := commit2_uops(i).FTQId
    }

    val commit2_valids = WireInit(VecInit(
        Seq.fill(p(FETCH_WIDTH))(false.B)
    ))

    val commit2_has_branch_taken_vec = WireInit(VecInit(
        Seq.fill(p(FETCH_WIDTH))(false.B)
    ))

    val commit2_has_branch = commit2_has_branch_taken_vec.asUInt.orR
    val commit2_branch_taken_idx = PriorityEncoder(commit2_has_branch_taken_vec)

    for(i <- 0 until p(FETCH_WIDTH)) {
        commit2_has_branch_taken_vec(i) := 
            commit2_uops(i).branchPredInfo.isBranch && 
            (commit2_uops(i).branchPredInfo.taken ^ commit2_hasExceptions(i))
    }

    for(i <- 0 until p(FETCH_WIDTH)) {
        commit2_valids(i) := 
            commit2_uops(i).valid && commit2_valid &&
            (
                (i.U <= commit2_minRedirectIdx && commit2_redirect) || 
                (!commit2_redirect && 
                    (commit2_has_branch && i.U <= commit2_branch_taken_idx || !commit2_has_branch)
                )
            )
    }

    // control checkpoint queue deq
    io.commit2_has_checkpoint := 
        commit2_allow_commit && commit2_valid && commit2_uops.map(
            uop => uop.opcode === OpcodeVal.BEQ ||
            uop.opcode === OpcodeVal.LB ||
            uop.opcode === OpcodeVal.SB ||
            uop.opcode === OpcodeVal.JALR ||
            uop.opcode === OpcodeVal.JAL
        ).reduce(_||_)


    // do commit here, may interect with emulator
    if(p(SIM_FLAG)) {
        val commit_api = Module(new CommitAPI)
        commit_api.io.allow_commit := commit2_allow_commit && commit2_valid
        commit_api.io.valids := Mux(
            commit2_allow_commit && commit2_valid, 
            commit2_valids,
            VecInit((0 until p(FETCH_WIDTH)).map(_ => false.B))
        )
        commit_api.io.pcs := Mux(
            commit2_allow_commit && commit2_valid, 
            VecInit(commit2_uops.map(_.pc)),
            VecInit((0 until p(FETCH_WIDTH)).map(_ => 0.U(p(ADDR_WIDTH).W)))
        )    
        commit_api.io.rds := Mux(
            commit2_allow_commit && commit2_valid, 
            VecInit(commit2_uops.map(_.rd)),
            VecInit((0 until p(FETCH_WIDTH)).map(_ => 0.U(p(AREG_WIDTH).W)))
        )
        commit_api.io.hasrds := Mux(
            commit2_allow_commit && commit2_valid, 
            VecInit(commit2_uops.map(_.HasRd)),
            VecInit((0 until p(FETCH_WIDTH)).map(_ => false.B))
        )
        commit_api.io.results := Mux(
            commit2_allow_commit && commit2_valid,
            commit2_results,
            VecInit((0 until p(FETCH_WIDTH)).map(_ => 0.U(p(DATA_WIDTH).W)))
        )
    }
}


