package MyCPU.backend

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

// commit pipeline
// judge next fetched rob item id use current head
// when all prf update ready, perform csr write back at next cycle

// commit0: deal with csr write and judge ready
// commit1: gen redirect and use commit api for sim
// perform csr update and csr readable check
class ROB(implicit p: Parameters) extends Module {
    val bankNum = p(FETCH_WIDTH)
    val bankBits = log2Ceil(bankNum)
    val size = 1 << p(ROBID_WIDTH)
    val perBankSize = size / bankNum
    val ptrWidth = log2Ceil(perBankSize)

    def CSRIndexHash(csr_id : UInt): UInt = {
        val mask = WireInit(0.U(p(CSR_COUNT).W)) // support csr count
        mask := Cat(
            CSRID.mhartid === csr_id,
            CSRID.mnstatus === csr_id,
            CSRID.scontext === csr_id,
            CSRID.pmpaddr0 === csr_id,
            CSRID.pmpcfg0 === csr_id,
            CSRID.mcause === csr_id,  
            CSRID.mepc === csr_id,
            CSRID.mtvec === csr_id,
            CSRID.mie === csr_id,
            CSRID.mideleg === csr_id,
            CSRID.medeleg === csr_id,
            CSRID.mstatus === csr_id,
            CSRID.satp === csr_id,
            CSRID.stval === csr_id,
            CSRID.scause === csr_id,
            CSRID.sepc === csr_id,
            CSRID.sscratch === csr_id,
            CSRID.senvcfg === csr_id,
            CSRID.scounteren === csr_id,
            CSRID.stvec === csr_id,
            CSRID.sie === csr_id,
            CSRID.sstatus === csr_id
        )
        return OHToUInt(mask)
    }

    val io = IO(new Bundle {
        val dispatch1_uops = Input(Vec(p(FETCH_WIDTH), new uOp))
        val inorder_locs = Output(Vec(p(FETCH_WIDTH), UInt(p(ROBID_WIDTH).W)))
        val inorder_csr_locs = Output(Vec(p(FETCH_WIDTH), UInt(p(ROBID_WIDTH).W)))
        val has_prev_csr_loc = Output(Vec(p(FETCH_WIDTH), Bool()))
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
        val rob_state = Output(Bool())

        val loadQueueRobEnable = Output(Vec(p(FETCH_WIDTH), new LoadQueueEnable))
        val storeQueueRobEnable = Output(Vec(p(FETCH_WIDTH), new StoreQueueEnable))

        val commit1_load_raw_harvards_i = Input(Vec(p(LDU_NUM), new LoadRAWHarvardInfo)) // commit1 get
        val commit1_load_raw_harvards = DecoupledIO(new LoadRAWHarvardInfo)
        val commit_redirect = DecoupledIO(new CommitUpdateInfo)
        val commit1_has_checkpoint = Output(Bool())

        val csr_read_ens = Input(Vec(p(SYS_ALU_NUM), Bool()))
        val csr_read_ids = Input(Vec(p(SYS_ALU_NUM), UInt(p(CSRID_WIDTH).W)))
        val csr_read_datas = Output(Vec(p(SYS_ALU_NUM), UInt(p(DATA_WIDTH).W)))

        // issue get csr readable state
		val csr_readable_check_reqs = Input(Vec(p(SYSIQ_SIZE), new CSRRDAbleCheckReq))
		val csr_readable_check_resps = Output(Vec(p(SYSIQ_SIZE), new CSRRDAbleCheckResp))

        val rat_commit_update = Output(Vec(p(FETCH_WIDTH), new RATCommitWriteReq))

        // to FTQ, release items and do BPU training,when this signal ready means BPU training done
        val ftq_release_reqs = DecoupledIO(Vec(p(FETCH_WIDTH), new FTQReleaseReq))

        // recycle free preg id to freeRegIdBuffer
        val freeRegIdBufferUpdate = DecoupledIO(Vec(p(FETCH_WIDTH), new FreeRegIdBufferWriteReq))
        val freeRobIdBufferUpdate = Output(Vec(p(FETCH_WIDTH), new ROBFreeIdWriteReq))
    })

    val normal::flush::Nil = Enum(2)
    val state = RegInit(normal)

    io.rob_state := state
    
    val robBanks = Seq.tabulate(bankNum)(
        b => Module(new SRAMImpl(perBankSize, ptrWidth, new uOp, "robBank_" + b.toString))
    )

    val csrWriteReqBanks = Seq.tabulate(bankNum)(
        b => Module(new SRAMImpl(perBankSize, ptrWidth, new ROBCSRWriteReq))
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

    val exceptionBanks = Seq.tabulate(bankNum)(
        b => Module(
            new SRAMImpl(perBankSize, ptrWidth, UInt(p(EXCEPTION_WIDTH).W), 
                "exceptionBank_" + b.toString)
        )
    )

    val isLoadBanks = Seq.tabulate(bankNum)(
        b => RegInit(0.U(perBankSize.W))
    )

    val isStoreBanks = Seq.tabulate(bankNum)(
        b => RegInit(0.U(perBankSize.W))
    )

    val robWbQueue = Module(new ROBWbQueue(32))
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

    val headPtr = RegInit(0.U(ptrWidth.W))
    val tailPtr = RegInit(0.U(ptrWidth.W))

    // pre load rob items
    val robReadPtr = WireInit(0.U(ptrWidth.W))

    // is there a valid dispatch enq ?
    val dispatch_valid = WireInit(false.B)
    val canEnq = (tailPtr + 1.U) =/= headPtr
    val canDeq = headPtr =/= tailPtr

    val commit0_uops = WireInit(VecInit(
        Seq.fill(bankNum)(0.U.asTypeOf(new uOp))
    ))
    val commit0_csrWriteReqs = WireInit(VecInit(
        Seq.fill(bankNum)(0.U.asTypeOf(new ROBCSRWriteReq))
    ))
    val commit0_flushPCs = WireInit(VecInit(
        Seq.fill(bankNum)(0.U(p(ADDR_WIDTH).W))
    ))
    val commit0_results = WireInit(VecInit(
        Seq.fill(bankNum)(0.U(p(DATA_WIDTH).W))
    ))
    val commit0_exceptions = WireInit(VecInit(
        Seq.fill(bankNum)(0.U(p(EXCEPTION_WIDTH).W))
    ))
    val commit0_rdys = WireInit(VecInit(
        Seq.fill(bankNum)(false.B)
    ))
    val commit0_hasExceptions = WireInit(VecInit(
        Seq.fill(bankNum)(false.B)
    ))

    dispatch_valid := Cat((0 until bankNum).map(
        b => io.dispatch1_uops(b).valid
    )).orR && state === normal

    io.inorder_locs := VecInit((0 until p(FETCH_WIDTH)).map(b =>
        Cat(tailPtr(ptrWidth - 1, 0), b.U(bankBits.W))
    ))

    io.robHeadPtr := headPtr
    io.robTailPtr := tailPtr

    for(b <- 0 until bankNum) {
        val enqBankRow = io.dispatch1_uops(b).rob_loc(p(ROBID_WIDTH) - 1, bankBits)
        val rdyBankRow = robWbQueue.io.rdyUpdateInfos(b).robLoc(p(ROBID_WIDTH) - 1, bankBits)
        val hasExceptionBankRow = robWbQueue.io.hasExceptionUpdateInfos(b).robLoc(p(ROBID_WIDTH) - 1, bankBits)

        robBanks(b).io.en := !(reset.asBool)
        robBanks(b).io.raddr := robReadPtr
        robBanks(b).io.wen := dispatch_valid && canEnq && state === normal
        robBanks(b).io.waddr := tailPtr
        robBanks(b).io.wdata := io.dispatch1_uops(b).asUInt
        robBanks(b).io.mask := ~(0.U)((new uOp).getWidth.W)

        csrWriteReqBanks(b).io.en := !(reset.asBool)
        csrWriteReqBanks(b).io.raddr := robReadPtr
        csrWriteReqBanks(b).io.wen := robWbQueue.io.csrWriteReqs(b).valid &&
            robWbQueue.io.csrWriteReqs(b).write_en && state === normal
        csrWriteReqBanks(b).io.waddr := robWbQueue.io.csrWriteReqs(b).robLoc(p(ROBID_WIDTH) - 1, bankBits)
        csrWriteReqBanks(b).io.wdata := robWbQueue.io.csrWriteReqs(b).asUInt
        csrWriteReqBanks(b).io.mask := ~(0.U)((new ROBCSRWriteReq).getWidth.W)

        flushPCBanks(b).io.en := !(reset.asBool)
        flushPCBanks(b).io.raddr := robReadPtr
        flushPCBanks(b).io.wen := robWbQueue.io.flushPCUpdateInfos(b).valid && state === normal
        flushPCBanks(b).io.waddr := robWbQueue.io.flushPCUpdateInfos(b).robLoc(p(ROBID_WIDTH) - 1, bankBits)
        flushPCBanks(b).io.wdata := robWbQueue.io.flushPCUpdateInfos(b).flush_pc
        flushPCBanks(b).io.mask := ~(0.U)(p(ADDR_WIDTH).W)

        resultBanks(b).io.en := !(reset.asBool)
        resultBanks(b).io.raddr := robReadPtr
        resultBanks(b).io.wen := robWbQueue.io.resultUpdateInfos(b).valid && state === normal
        resultBanks(b).io.waddr := robWbQueue.io.resultUpdateInfos(b).robLoc(p(ROBID_WIDTH) - 1, bankBits)
        resultBanks(b).io.wdata := robWbQueue.io.resultUpdateInfos(b).result
        resultBanks(b).io.mask := ~(0.U)(p(DATA_WIDTH).W)

        exceptionBanks(b).io.en := !(reset.asBool)
        exceptionBanks(b).io.raddr := robReadPtr
        exceptionBanks(b).io.wen := robWbQueue.io.exceptionUpdateInfos(b).valid && state === normal
        exceptionBanks(b).io.waddr := robWbQueue.io.exceptionUpdateInfos(b).robLoc(p(ROBID_WIDTH) - 1, bankBits)
        exceptionBanks(b).io.wdata := robWbQueue.io.exceptionUpdateInfos(b).exceptionType
        exceptionBanks(b).io.mask := ~(0.U)(p(EXCEPTION_WIDTH).W)

        when(dispatch_valid && state === normal) {
            rdyBanks(b) := (rdyBanks(b) | 
                ((robWbQueue.io.rdyUpdateInfos(b).valid && robWbQueue.io.rdyUpdateInfos(b).rdy) << rdyBankRow)) &
                ~(dispatch_valid << enqBankRow)
            hasExceptionBanks(b) := (hasExceptionBanks(b) | (
                    (robWbQueue.io.hasExceptionUpdateInfos(b).valid && 
                        robWbQueue.io.hasExceptionUpdateInfos(b).hasException) << hasExceptionBankRow
                )) & ~(dispatch_valid << enqBankRow)
        }
        .otherwise {
            when(state === normal) {
                rdyBanks(b) := rdyBanks(b) | 
                    ((robWbQueue.io.rdyUpdateInfos(b).valid && robWbQueue.io.rdyUpdateInfos(b).rdy) << rdyBankRow)
                hasExceptionBanks(b) := hasExceptionBanks(b) | (
                        (robWbQueue.io.hasExceptionUpdateInfos(b).valid && 
                            robWbQueue.io.hasExceptionUpdateInfos(b).hasException) << hasExceptionBankRow
                    )
            }
        }

        when(io.dispatch1_uops(b).valid && state === normal) {
            isLoadBanks(b) := isLoadBanks(b) | ((io.dispatch1_uops(b).opcode === OpcodeVal.LB).asUInt << io.inorder_locs(b)(p(ROBID_WIDTH) - 1, bankBits))
            isStoreBanks(b) := isStoreBanks(b) | ((io.dispatch1_uops(b).opcode === OpcodeVal.SB).asUInt << io.inorder_locs(b)(p(ROBID_WIDTH) - 1, bankBits))
        } 

        io.loadQueueRobEnable(b).valid := isLoadBanks(b)(headPtr)
        io.storeQueueRobEnable(b).valid := isStoreBanks(b)(headPtr)

        io.loadQueueRobEnable(b).robLoc := Cat(headPtr, b.U(bankBits.W))
        io.storeQueueRobEnable(b).robLoc := Cat(headPtr, b.U(bankBits.W))       
    }

    commit0_uops := VecInit((0 until bankNum).map(
        b => Mux(
            state === normal && RegNext(canDeq), 
            robBanks(b).io.rdata.asTypeOf(new uOp), 
            0.U.asTypeOf(new uOp)
        )   
    ))
    commit0_csrWriteReqs := VecInit((0 until bankNum).map(
        b => Mux(
            state === normal && RegNext(canDeq), 
            csrWriteReqBanks(b).io.rdata.asTypeOf(new ROBCSRWriteReq),
            0.U.asTypeOf(new ROBCSRWriteReq)
        )
    ))
    commit0_flushPCs := VecInit((0 until bankNum).map(
        b => Mux(
            state === normal && RegNext(canDeq),
            flushPCBanks(b).io.rdata,
            0.U
        )
    ))
    commit0_results := VecInit((0 until bankNum).map(
        b => Mux(state === normal && RegNext(canDeq), resultBanks(b).io.rdata, 0.U)
    ))
    commit0_exceptions := VecInit((0 until bankNum).map(
        b => Mux(state === normal && RegNext(canDeq), exceptionBanks(b).io.rdata, 0.U) 
    ))
    commit0_rdys := VecInit((0 until bankNum).map(
        b => Mux(state === normal && RegNext(canDeq), RegNext(rdyBanks(b)(robReadPtr)), false.B)
    ))
    commit0_hasExceptions := VecInit((0 until bankNum).map(
        b => Mux(state === normal && RegNext(canDeq), RegNext(hasExceptionBanks(b)(robReadPtr)), false.B)
    ))

    // commit0 input
    // commit0 decide next headPtr/robReadPtr
    // if has exception and sys inst is in front of the first exception, flush occured after commit1
    // if has exception and no sys inst in front of the first exception, flush occured at commit0
    // if no exception and have sys inst, flush may occured after commit1, will wait for all non sys inst ready
    // if no exception and no sys inst, commit0 will wait for all insts' rdy

    val commit0_has_exception = WireInit(false.B)
    val commit0_exception_idx = WireInit(0.U(bankBits.W))
    val commit0_min_exception_idx = WireInit(0.U(bankBits.W))

    // valid mask enter commit1, before the first 
    val commit0_valid_mask_o = WireInit(VecInit(
        Seq.fill(bankNum)(false.B)
    ))
    val commit0_uops_o = WireInit(VecInit(
        Seq.fill(bankNum)(0.U.asTypeOf(new uOp))
    ))
    val commit0_results_o = WireInit(VecInit(
        Seq.fill(bankNum)(0.U(p(DATA_WIDTH).W))
    ))

    // default is commit0 uop valids
    val commit0_valid_mask = VecInit(commit0_uops.map(_.valid))
    val commit0_flushPCs_o0 = WireInit(VecInit(
        Seq.fill(bankNum)(0.U(p(ADDR_WIDTH).W))
    ))
    val commit0_flushPCs_o = WireInit(VecInit(
        Seq.fill(bankNum)(0.U(p(ADDR_WIDTH).W))
    ))_
    val commit0_exceptions_o0 = WireInit(VecInit(
        Seq.fill(bankNum)(0.U(p(EXCEPTION_WIDTH).W))
    ))
    val commit0_exceptions_o = WireInit(VecInit(
        Seq.fill(bankNum)(0.U(p(EXCEPTION_WIDTH).W))
    ))
    val commit0_has_exception_o = WireInit(false.B)
    // csr rw impl as below
    // csr regfiles
    // 21
    val sstatus = RegInit(0.U(p(DATA_WIDTH).W)) // 0x100
    val sie = RegInit(0.U(p(DATA_WIDTH).W)) // 0x104
    val stvec = RegInit(0.U(p(DATA_WIDTH).W)) // 0x105
    val scounteren = RegInit(0.U(p(DATA_WIDTH).W)) // 0x106

    val senvcfg = RegInit(0.U(p(DATA_WIDTH).W)) // 0x10A
    val sscratch = RegInit(0.U(p(DATA_WIDTH).W)) // 0x140
    val sepc = RegInit(0.U(p(DATA_WIDTH).W)) // 0x141
    val scause = RegInit(0.U(p(DATA_WIDTH).W)) // 0x142
    val stval = RegInit(0.U(p(DATA_WIDTH).W)) // 0x143

    val satp = RegInit(0.U(p(DATA_WIDTH).W)) // 0x180
        
    val mstatus = RegInit("hA00000000".U(p(DATA_WIDTH).W)) // 0x300

    val medeleg = RegInit(0.U(p(DATA_WIDTH).W)) // 0x302
    val mideleg = RegInit(0.U(p(DATA_WIDTH).W)) // 0x303
    val mie = RegInit(0.U(p(DATA_WIDTH).W)) // 0x304
    val mtvec = RegInit(0.U(p(DATA_WIDTH).W)) // 0x305

    val mepc = RegInit(0.U(p(DATA_WIDTH).W)) // 0x341
    val mcause = RegInit(0.U(p(DATA_WIDTH).W)) // 0x342

    val pmpcfg0 = RegInit("h1F".U(p(DATA_WIDTH).W)) // 0x3a0

    val pmpaddr0 = RegInit("h3FFFFFFFFFFFFF".U(p(DATA_WIDTH).W)) // 0x3b0

    val scontext = RegInit(0.U(p(DATA_WIDTH).W)) // 0x5A8

    val mnstatus = RegInit(0.U(p(DATA_WIDTH).W)) // 0x744

    val mhartid = RegInit(0.U(p(DATA_WIDTH).W)) // 0xF14    

    // csr newest writer id
    val csr_writer_id_table = RegInit(VecInit(
        Seq.fill(p(CSR_COUNT))(0.U(p(ROBID_WIDTH).W))
    ))

    val csr_writer_busy_table = RegInit(VecInit(
        Seq.fill(p(CSR_COUNT))(false.B)
    ))

    // when dispatch valid, update csr_writer_id_table and csr_writer_busy_table
    // parallel update need to account repeated
    val csr_dispatch_write_mask = WireInit(VecInit(
        Seq.fill(bankNum)(false.B)
    ))
    dontTouch(csr_dispatch_write_mask)
    // for every csr read, we return the last inst robLoc who do csr write on the same csr id
    for(b <- 0 until bankNum) {
        val write_en = io.dispatch1_uops(b).opcode === OpcodeVal.CSR && 
            io.dispatch1_uops(b).valid && io.dispatch1_uops(b).funct3 =/= 0.U

        val csr_id = io.dispatch1_uops(b).imm(p(CSRID_WIDTH) - 1, 0)
        if(b < bankNum - 1) {
            // have same csr_id write backward ?
            val backward_valid_mask = WireInit(VecInit(
                Seq.fill(bankNum - b - 1)(false.B)
            ))
            for(b1 <- b + 1 until bankNum) {
                val backward_write_en = io.dispatch1_uops(b1).opcode === OpcodeVal.CSR && 
                    io.dispatch1_uops(b1).valid && io.dispatch1_uops(b1).funct3 =/= 0.U
                backward_valid_mask(b1 - b - 1) := backward_write_en && write_en &&
                    (io.dispatch1_uops(b1).imm(p(CSRID_WIDTH) - 1, 0) === csr_id)
            }
            // decide whether to update current csr write to csr writer id/busy table
            csr_dispatch_write_mask(b) := write_en && !(backward_valid_mask.asUInt.orR)
        }
        else {
            csr_dispatch_write_mask(b) := write_en
        }

        val hash = CSRIndexHash(csr_id)
        val read_en = write_en
        if(b > 0) {
            // use forward last (robLoc, offset)
            val forward_write_same_csr_mask = WireInit(VecInit(
                Seq.fill(bankNum)(false.B)
            ))
            for(b1 <- 0 until bankNum) {
                forward_write_same_csr_mask(b1) := false.B
            }
            for(b1 <- 0 until b) {
                val forward_write_en = io.dispatch1_uops(b1).opcode === OpcodeVal.CSR && 
                    io.dispatch1_uops(b1).valid && io.dispatch1_uops(b1).funct3 =/= 0.U                
                forward_write_same_csr_mask(b - b1 - 1) := 
                    forward_write_en && write_en && csr_id === io.dispatch1_uops(b1).imm(p(CSRID_WIDTH) - 1, 0)
            }
            val has_forward_written = forward_write_same_csr_mask.asUInt.orR
            val forward_last_written_idx = (bankNum - 1).U - PriorityEncoder(forward_write_same_csr_mask)
            // the last writer of this csr_id which the b th dispatch uop saw 
            io.inorder_csr_locs(b) := Mux(
                has_forward_written, 
                Cat(tailPtr, forward_last_written_idx), // within this pack ?
                csr_writer_id_table(hash)
            )
            io.has_prev_csr_loc(b) := Mux(
                has_forward_written, 
                true.B, // within this pack ?
                csr_writer_busy_table(hash)
            )
        }
        else {
            // use current csr_writer_id/busy table state
            io.inorder_csr_locs(b) := csr_writer_id_table(hash)
            io.has_prev_csr_loc(b) := csr_writer_busy_table(hash)
        }
    }

    // write newest csr write id
    // csr RAW within a dispatch pack, how to fix this case ?
    // when multiple write occured, use a counter, mark csr inst issued once a period
    for(b <- 0 until bankNum) {
        val writer_id = Cat(tailPtr, b.U)
        val csr_id = io.dispatch1_uops(b).imm(p(CSRID_WIDTH) - 1, 0)
        val hash = CSRIndexHash(csr_id)
        val is_csr = io.dispatch1_uops(b).valid &&
            io.dispatch1_uops(b).opcode === OpcodeVal.CSR &&
            io.dispatch1_uops(b).funct3 =/= 0.U

        when(csr_dispatch_write_mask(b) && is_csr) {
            csr_writer_busy_table(hash) := true.B
            csr_writer_id_table(hash) := writer_id
        }
    }

    // wires
    // do not do csr ops after trap inst / first exception idx
    val is_trap_vec = WireInit(VecInit(
        Seq.fill(bankNum)(false.B)
    ))
    val first_trap_idx = WireInit(0.U(bankBits.W))
    val has_trap = WireInit(false.B)

    val trap_exception_type = WireInit(0.U(p(EXCEPTION_WIDTH).W))
    val trap_flush_pc = WireInit(0.U(p(ADDR_WIDTH).W))

    is_trap_vec := VecInit((0 until bankNum).map(
        b => commit0_uops(b).opcode === OpcodeVal.CSR &&
        commit0_valid_mask(b) && 
        commit0_uops(b).funct3 === 0.U
    ))
    has_trap := is_trap_vec.asUInt.orR

    first_trap_idx := PriorityEncoder(is_trap_vec)

    // if has csr/trap inst, enter csr_writing next cycle
    // then when current inst ready, write csr
    // if cnt reached fetchWidth - 1 or exception_idx or trap inst, marked as done
    val csr_write_cnt = RegInit(0.U(bankBits.W))
    val csr_widle::csr_writing::Nil = Enum(2)
    val csr_write_state = RegInit(csr_widle)

    // is trap inst handled, if handled, end csr writing
    val trap_handled_reg = RegInit(false.B)

    val csr_write_en = WireInit(false.B)
    val csr_write_id = WireInit(0.U(p(CSRID_WIDTH).W))
    val csr_write_data = WireInit(0.U(p(DATA_WIDTH).W))

    // trap impl
    val is_trap = WireInit(false.B)
    val trap_id = WireInit(0.U(p(CSRID_WIDTH).W))

    val priv_mode = RegInit("b11".U(2.W)) // default is Machine Mode
    val next_priv_mode = WireInit(0.U(2.W))

    val ecall_cause = WireInit(0.U(p(DATA_WIDTH).W))
    val ebreak_cause = WireInit(0.U(p(DATA_WIDTH).W))
    val mret_cause = WireInit(0.U(p(DATA_WIDTH).W))
    val sret_cause = WireInit(0.U(p(DATA_WIDTH).W))

    val ecall_mstatus = WireInit(0.U(p(DATA_WIDTH).W))
    val ecall_sstatus = WireInit(0.U(p(DATA_WIDTH).W))

    val mret_mstatus = WireInit(0.U(p(DATA_WIDTH).W))
    val sret_sstatus = WireInit(0.U(p(DATA_WIDTH).W))

    val enter_smode = WireInit(false.B)

    when(csr_write_state === csr_widle) {
        csr_write_cnt := 0.U
        csr_write_state := Mux(
            commit0_uops.map(
                uop => (uop.opcode === OpcodeVal.CSR) && uop.valid
            ).reduce(_||_), 
            csr_writing, 
            csr_write_state
        )
        // clear trap handle state
        trap_handled_reg := false.B
        csr_write_en := false.B
        csr_write_id := 0.U
        csr_write_data := 0.U
    }
    .otherwise {
        csr_write_state := Mux(
            (csr_write_cnt === (bankNum - 1).U && commit0_rdys(csr_write_cnt)) || 
            trap_handled_reg || (is_trap && csr_write_cnt === first_trap_idx) || // trap handled or last is trap
            (csr_write_cnt === commit0_exception_idx && commit0_has_exception),  
            csr_widle, 
            csr_write_state
        )
        csr_write_cnt := Mux(
            (csr_write_cnt === (bankNum - 1).U && commit0_rdys(csr_write_cnt)) || 
            trap_handled_reg || (is_trap && csr_write_cnt === first_trap_idx) || // trap handled or last is trap
            (csr_write_cnt === commit0_exception_idx && commit0_has_exception),
            0.U,            
            csr_write_cnt + (commit0_rdys(csr_write_cnt) || !commit0_valid_mask(csr_write_cnt))
        )
        trap_handled_reg := Mux(
            csr_write_cnt === first_trap_idx && is_trap, true.B, trap_handled_reg)
        csr_write_en := commit0_csrWriteReqs(csr_write_cnt).write_en &&
            commit0_csrWriteReqs(csr_write_cnt).valid && 
            commit0_rdys(csr_write_cnt)
        csr_write_id := commit0_csrWriteReqs(csr_write_cnt).csr_id
        csr_write_data := commit0_csrWriteReqs(csr_write_cnt).csr_write_data
    }

    is_trap := csr_write_cnt === first_trap_idx && is_trap_vec.asUInt.orR
    trap_id := commit0_uops(csr_write_cnt).imm(p(CSRID_WIDTH) - 1, 0)

    enter_smode := medeleg(11)

    ebreak_cause := Mux(
        is_trap && trap_id === TRAPID.ebreak,
        Cat(false.B, CAUSE_EXCEPTION_VAL.BreakPoint),
        0.U
    )

    ecall_cause := 0.U
    switch(priv_mode) {
        is("b00".U) {
            ecall_cause := Cat(false.B, CAUSE_EXCEPTION_VAL.EnvCallUMode)
        }
        is("b01".U) {
            ecall_cause := Cat(false.B, CAUSE_EXCEPTION_VAL.EnvCallSMode)
        }
        is("b11".U) {
            ecall_cause := Cat(false.B, CAUSE_EXCEPTION_VAL.EnvCallMMode)
        }
    }

    mret_cause := Mux(
        priv_mode(1), 
        mcause, 
        Cat(mcause(p(DATA_WIDTH) - 1), CAUSE_EXCEPTION_VAL.IllegalInst)
    )

    sret_cause := Mux(
        priv_mode.orR && !mstatus(22), // MStatus TSR == 1, error
        scause,
        Cat(scause(p(DATA_WIDTH) - 1), CAUSE_EXCEPTION_VAL.IllegalInst)
    )

    // MIE -> MPIE, MIE <- 0
    ecall_mstatus := Cat(
        mstatus(p(DATA_WIDTH) - 1, 13),
        priv_mode, // MPP(12, 11)
        mstatus(10, 8),
        mstatus(3), // MPIE <- MIE
        mstatus(6, 4),
        false.B, // MIE <- 0
        mstatus(2, 0)
    )

    ecall_sstatus := Cat(
        sstatus(p(DATA_WIDTH) - 1, 9),
        priv_mode(0), // SPP, 0: U, 1:S
        sstatus(7, 6),
        sstatus(1), // SPIE <- SIE
        sstatus(4, 2),
        false.B, // SIE <- 0
        sstatus(0)
    )

    mret_mstatus := Cat(
        mstatus(p(DATA_WIDTH) - 1, 18),
        Mux(mstatus(12, 11) === "b11".U, false.B, mstatus(17)), // MPP == MMode ? MPRIV <- 0
        mstatus(16, 13),
        "b00".U, // MPP(12, 11) reset to U Mode
        mstatus(10, 8),
        true.B, // MPIE <- 1
        mstatus(6, 4),
        mstatus(7), // MIE <- MPIE
        mstatus(2, 0)
    )

    sret_sstatus := Cat(
        sstatus(p(DATA_WIDTH) - 1, 9),
        false.B, // SPP <- 0
        sstatus(7, 6),
        true.B, // SPIE <- 1
        sstatus(4, 2),
        sstatus(5), // SIE <- SPIE
        sstatus(0)
    )

    // to do: impl sret/mret
    next_priv_mode := priv_mode

    switch(trap_id) {
        is(TRAPID.ecall) {
            next_priv_mode := Mux(enter_smode, "b01".U, "b11".U)
        }
        is(TRAPID.mret) {
            next_priv_mode := Mux(is_trap, mstatus(12, 11), priv_mode) // MPP [M/S/U]
        }
        is(TRAPID.sret) {
            next_priv_mode := Mux(is_trap, Cat(false.B, sstatus(8)), priv_mode) // SPP [U/S]
        }
    }

    priv_mode := Mux(is_trap && csr_write_state === csr_writing, next_priv_mode, priv_mode)

    // csr r/w handle at csr_writing state
    for(b <- 0 until p(SYS_ALU_NUM)) {
        io.csr_read_datas(b) := 0.U
        // csr ops
        switch(io.csr_read_ids(b)) {
            is(CSRID.sstatus) {
                io.csr_read_datas(b) := Mux(io.csr_read_ens(b), sstatus, 0.U)
            }
            is(CSRID.sie) {
                io.csr_read_datas(b) := Mux(io.csr_read_ens(b), sie, 0.U)
            }
            is(CSRID.stvec) {
                io.csr_read_datas(b) := Mux(io.csr_read_ens(b), stvec, 0.U)
            }
            is(CSRID.scounteren) {
                io.csr_read_datas(b) := Mux(io.csr_read_ens(b), scounteren, 0.U)
            }
            is(CSRID.senvcfg) {
                io.csr_read_datas(b) := Mux(io.csr_read_ens(b), senvcfg, 0.U)
            }
            is(CSRID.sscratch) {
                io.csr_read_datas(b) := Mux(io.csr_read_ens(b), sscratch, 0.U)
            }
            is(CSRID.sepc) {
                io.csr_read_datas(b) := Mux(io.csr_read_ens(b), sepc, 0.U)
            }
            is(CSRID.scause) {
                io.csr_read_datas(b) := Mux(io.csr_read_ens(b), scause, 0.U)
            }
            is(CSRID.stval) {
                io.csr_read_datas(b) := Mux(io.csr_read_ens(b), stval, 0.U)
            }
            is(CSRID.satp) {
                io.csr_read_datas(b) := Mux(io.csr_read_ens(b), satp, 0.U)
            }
            is(CSRID.mstatus) {
                io.csr_read_datas(b) := Mux(io.csr_read_ens(b), mstatus, 0.U)
            }
            is(CSRID.medeleg) {
                io.csr_read_datas(b) := Mux(io.csr_read_ens(b), medeleg, 0.U)
            }
            is(CSRID.mideleg) {
                io.csr_read_datas(b) := Mux(io.csr_read_ens(b), mideleg, 0.U)
            }
            is(CSRID.mie) {
                io.csr_read_datas(b) := Mux(io.csr_read_ens(b), mie, 0.U)
            }
            is(CSRID.mtvec) {
                io.csr_read_datas(b) := Mux(io.csr_read_ens(b), mtvec, 0.U)
            }
            is(CSRID.mepc) {
                io.csr_read_datas(b) := Mux(io.csr_read_ens(b), mepc, 0.U)
            }
            is(CSRID.mcause) {
                io.csr_read_datas(b) := Mux(io.csr_read_ens(b), mcause, 0.U)
            }
            is(CSRID.pmpcfg0) {
                io.csr_read_datas(b) := Mux(io.csr_read_ens(b), pmpcfg0, 0.U)
            }
            is(CSRID.pmpaddr0) {
                io.csr_read_datas(b) := Mux(io.csr_read_ens(b), pmpaddr0, 0.U)
            }    
            is(CSRID.scontext) {
                io.csr_read_datas(b) := Mux(io.csr_read_ens(b), scontext, 0.U)
            }    
            is(CSRID.mnstatus) {
                io.csr_read_datas(b) := Mux(io.csr_read_ens(b), mnstatus, 0.U)
            }
            is(CSRID.mhartid) {
                io.csr_read_datas(b) := Mux(io.csr_read_ens(b), mhartid, 0.U)
            }
        }
    }

    when(csr_write_en && csr_write_id === CSRID.sstatus) {
        sstatus := csr_write_data
    }
    .elsewhen(is_trap) {
        switch(trap_id) {
            is(TRAPID.ecall) {
                sstatus := Mux(enter_smode, ecall_sstatus, sstatus)
            }
            is(TRAPID.sret) {
                sstatus := Mux(priv_mode.orR && !mstatus(22), sret_sstatus, sstatus)
            }
        }
    }

    when(csr_write_en && csr_write_id === CSRID.sie) {
        sie := csr_write_data
    }

    when(csr_write_en && csr_write_id === CSRID.stvec) {
        stvec := csr_write_data
    }

    when(csr_write_en && csr_write_id === CSRID.scounteren) {
        scounteren := csr_write_data
    }

    when(csr_write_en && csr_write_id === CSRID.senvcfg) {
        senvcfg := csr_write_data
    }

    when(csr_write_en && csr_write_id === CSRID.sscratch) {
        sscratch := csr_write_data
    }

    when(csr_write_en && csr_write_id === CSRID.sepc) {
        sepc := csr_write_data
    }
    .elsewhen(is_trap && 
        priv_mode === "b01".U && 
        (trap_id === TRAPID.ecall || trap_id === TRAPID.ebreak)
    ) {
        sepc := commit0_uops(csr_write_cnt).pc
    }

    when(csr_write_en && csr_write_id === CSRID.scause) {
        scause := csr_write_data
    }
    .elsewhen(is_trap &&
        next_priv_mode === "b01".U 
    ) {
        switch(trap_id) {
            is(TRAPID.ecall) {
                scause := ecall_cause
            }
            is(TRAPID.ebreak) {
                scause := ebreak_cause
            }
            is(TRAPID.sret) {
                scause := sret_cause
            }
        }
    }
    
    when(csr_write_en && csr_write_id === CSRID.stval) {
        stval := csr_write_data
    }

    when(csr_write_en && csr_write_id === CSRID.satp) {
        satp := csr_write_data
    }

    when(csr_write_en && csr_write_id === CSRID.mstatus) {
        mstatus := csr_write_data
    }
    .elsewhen(is_trap) {
        // no debug mode
        switch(trap_id) {
            is(TRAPID.ecall) {
                // medeleg is 1, update sstatus
                mstatus := Mux(enter_smode, mstatus, ecall_mstatus)
            }
            is(TRAPID.mret) {
                mstatus := mret_mstatus
            }
        }
    }

    when(csr_write_en && csr_write_id === CSRID.medeleg) {
        medeleg := csr_write_data
    }

    when(csr_write_en && csr_write_id === CSRID.mideleg) {
        mideleg := csr_write_data
    }

    when(csr_write_en && csr_write_id === CSRID.mie) {
        mie := csr_write_data
    }

    when(csr_write_en && csr_write_id === CSRID.mtvec) {
        mtvec := csr_write_data
    }

    when(csr_write_en && csr_write_id === CSRID.mepc) {
        mepc := csr_write_data
    }
    .elsewhen(
        is_trap && 
        (trap_id === TRAPID.ecall || trap_id === TRAPID.ebreak) &&
        priv_mode(1)    
    ) {
        mepc := commit0_uops(csr_write_cnt).pc
    }

    when(csr_write_en && csr_write_id === CSRID.mcause) {
        mcause := csr_write_data
    }
    .elsewhen(is_trap && next_priv_mode(1)) {
        switch(trap_id) {
            is(TRAPID.ecall) {
                mcause := ecall_cause
            }
            is(TRAPID.ebreak) {
                mcause := ebreak_cause
            }
            is(TRAPID.mret) {
                mcause := mret_cause
            }
        }
    }

    when(csr_write_en && csr_write_id === CSRID.pmpcfg0) {
        pmpcfg0 := csr_write_data
    }

    when(csr_write_en && csr_write_id === CSRID.pmpaddr0) {
        pmpaddr0 := csr_write_data
    }

    when(csr_write_en && csr_write_id === CSRID.scontext) {
        scontext := csr_write_data
    }

    when(csr_write_en && csr_write_id === CSRID.mnstatus) {
        mnstatus := csr_write_data
    }

    // update csr writer status during csr_writing
    switch(Cat(csr_write_en, is_trap && csr_write_state === csr_writing)) {
        is("b10".U) {
            val hash = CSRIndexHash(csr_write_id)
            // newest id in rob has
            val freed = commit0_uops(csr_write_cnt).rob_loc ===
                csr_writer_id_table(hash)
                
            csr_writer_id_table(hash) := Mux(
                freed, 0.U, csr_writer_id_table(hash)
            )
            csr_writer_busy_table(hash) := !freed
        }
        is("b01".U) {
            val cause_hash = Mux(
                is_trap && next_priv_mode === "b01".U, 
                CSRIndexHash(CSRID.scause), 
                Mux(is_trap && next_priv_mode(1), CSRIndexHash(CSRID.mcause), 0.U)
            )

            val status_hash = Mux(
                is_trap && next_priv_mode === "b01".U,
                CSRIndexHash(CSRID.sstatus),
                Mux(is_trap && next_priv_mode(1), CSRIndexHash(CSRID.mstatus), 0.U)
            )
            val epc_hash = Mux(
                is_trap && priv_mode === "b01".U && 
                    (trap_id === TRAPID.ecall || trap_id === TRAPID.ebreak),
                CSRIndexHash(CSRID.sepc),
                Mux(
                    is_trap && priv_mode(1) &&
                    (trap_id === TRAPID.ecall || trap_id === TRAPID.ebreak),
                    CSRIndexHash(CSRID.mepc),
                    0.U
                )
            )
            val cause_freed = commit0_uops(csr_write_cnt).rob_loc === 
                csr_writer_id_table(cause_hash)
            val status_freed = commit0_uops(csr_write_cnt).rob_loc === 
                csr_writer_id_table(status_hash)
            val epc_freed = commit0_uops(csr_write_cnt).rob_loc === 
                csr_writer_id_table(epc_hash)
            dontTouch(cause_freed)
            dontTouch(status_freed)
            dontTouch(epc_freed)
            csr_writer_busy_table(cause_hash) := !cause_freed
            csr_writer_id_table(cause_hash) := Mux(
                !cause_freed, csr_writer_id_table(cause_hash), 0.U)

            csr_writer_busy_table(status_hash) := !status_freed
            csr_writer_id_table(status_hash) := Mux(
                !status_freed, csr_writer_id_table(status_hash), 0.U)

            csr_writer_busy_table(epc_hash) := !epc_freed
            csr_writer_id_table(epc_hash) := Mux(
                !epc_freed, csr_writer_id_table(epc_hash), 0.U)            
        }
    }

    // get readable state for sys iq items
    // inst's read also the newest write, means this read depend no inst of write
    for(i <- 0 until p(SYSIQ_SIZE)) {
        val writing_loc = commit0_uops(csr_write_cnt).csr_loc
        val csr_hash = CSRIndexHash(io.csr_readable_check_reqs(i).csr_id)

        io.csr_readable_check_resps(i).valid := io.csr_readable_check_reqs(i).valid
        io.csr_readable_check_resps(i).ready := 
            (writing_loc === io.csr_readable_check_reqs(i).rob_loc && csr_write_state === csr_writing) ||
            !csr_writer_busy_table(csr_hash)
    }

    commit0_has_exception := commit0_hasExceptions.asUInt.orR
    commit0_exception_idx := PriorityEncoder(commit0_hasExceptions)

    commit0_min_exception_idx := Mux(
        (commit0_exception_idx < first_trap_idx) && commit0_has_exception,
        commit0_exception_idx,
        first_trap_idx
    )

    val mtvec_target = WireInit(0.U(p(ADDR_WIDTH).W))
    val stvec_target = WireInit(0.U(p(ADDR_WIDTH).W))
    
    mtvec_target := Mux(
        mtvec(0), 
        Cat(mtvec(p(ADDR_WIDTH) - 1, 2), "b00".U(2.W)) + (mcause << 2.U),
        Cat(mtvec(p(ADDR_WIDTH) - 1, 2), "b00".U(2.W))
    )

    stvec_target := Mux(
        stvec(0),
        Cat(stvec(p(ADDR_WIDTH) - 1, 2), "b00".U(2.W)) + (scause << 2.U),
        Cat(stvec(p(ADDR_WIDTH) - 1, 2), "b00".U(2.W))        
    )

    switch(trap_id) {
        is(TRAPID.ecall) {
            trap_exception_type := 
                ecall_cause(p(EXCEPTION_WIDTH) - 1, 0)
            trap_flush_pc := Mux(
                next_priv_mode(1), mtvec_target, 
                Mux(next_priv_mode(0), stvec_target, 0.U)
            )
        }
        is(TRAPID.ebreak) {
            trap_exception_type := 
                ebreak_cause(p(EXCEPTION_WIDTH) - 1, 0)
            trap_flush_pc := Mux(
                next_priv_mode(1), mtvec_target, 
                Mux(next_priv_mode(0), stvec_target, 0.U)
            )
        }
        is(TRAPID.mret) {
            trap_exception_type := Mux(
                priv_mode(1), 
                CAUSE_EXCEPTION_VAL.Normal(p(EXCEPTION_WIDTH) - 1, 0), 
                CAUSE_EXCEPTION_VAL.IllegalInst(p(EXCEPTION_WIDTH) - 1, 0)
            )
            trap_flush_pc := mepc            
        }
        is(TRAPID.sret) {
            trap_exception_type := Mux(
                priv_mode.orR && !mstatus(22), // MStatus TSR = 1, error
                CAUSE_EXCEPTION_VAL.Normal(p(EXCEPTION_WIDTH) - 1, 0),
                CAUSE_EXCEPTION_VAL.IllegalInst(p(EXCEPTION_WIDTH) - 1, 0)
            )
            trap_flush_pc := sepc 
        }        
    }

    commit0_has_exception_o := commit0_has_exception || 
        (is_trap && csr_write_cnt === first_trap_idx && csr_write_state === csr_writing) ||
        trap_handled_reg // now reached trap inst
    
    for(b <- 0 until bankNum) {
        commit0_exceptions_o0(b) := commit0_exceptions(b)
        commit0_flushPCs_o0(b) := commit0_flushPCs(b)
        when(is_trap_vec(b) && b.U === first_trap_idx) {
            commit0_exceptions_o0(b) := trap_exception_type
            commit0_flushPCs_o0(b) := trap_flush_pc
        }
    }
    
    // when csr write done and traps done, commit the valid insts
    // have exception
    val commit0_handle_done = WireInit(false.B)
    val commit0_csr_write_done = WireInit(false.B)
    val commit0_before_exception_all_ready = WireInit(false.B)
    val commit0_all_ready = WireInit(false.B)

    dontTouch(commit0_before_exception_all_ready)
    dontTouch(commit0_all_ready)
    dontTouch(commit0_valid_mask)
    dontTouch(commit0_uops)

    commit0_before_exception_all_ready := 
        VecInit((0 until bankNum).map(
            b => (b.U >= commit0_min_exception_idx) ||
                !commit0_valid_mask(b) ||
                (
                    commit0_valid_mask(b) && commit0_rdys(b) &&
                    b.U <= commit0_min_exception_idx
                ) || 
                commit0_uops(b).opcode === OpcodeVal.SB
        )).asUInt.andR
        
    commit0_csr_write_done :=         
        (
            (
                (
                    (csr_write_cnt === (bankNum - 1).U && commit0_rdys(csr_write_cnt)) || // all judge done
                    trap_handled_reg || (is_trap && csr_write_cnt === first_trap_idx) || // trap inst handled or last is trap
                    (csr_write_cnt === commit0_exception_idx && commit0_has_exception) // handled exception inst
                ) && 
                csr_write_state === csr_writing // when have csr/trap ops
            ) ||
            (
                csr_write_state === csr_widle &&
                !commit0_uops.map(
                    uop => uop.opcode === OpcodeVal.CSR && uop.valid
                ).reduce(_||_) // when no csr/trap ops               
            )
        )
    commit0_all_ready := 
        VecInit((0 until bankNum).map(
            b => !commit0_valid_mask(b) || 
            (
                commit0_valid_mask(b) && commit0_rdys(b) 
            ) || commit0_uops(b).opcode === OpcodeVal.SB
        )).asUInt.andR

    // all insts before exception inst are ready
    // should have a valid inst
    commit0_handle_done := Mux(
        commit0_has_exception_o,
        // before exception valid insts all ready and csr write done
        commit0_before_exception_all_ready && commit0_csr_write_done && commit0_valid_mask.asUInt.orR,
        // valid insts all ready and csr write done
        commit0_all_ready && commit0_csr_write_done && commit0_valid_mask.asUInt.orR
    )

    commit0_valid_mask_o := Mux(
        commit0_handle_done,
        commit0_valid_mask, 
        VecInit((0 until bankNum).map(_ => false.B))
    )
    commit0_uops_o := Mux(
        commit0_handle_done,
        commit0_uops,
        VecInit((0 until bankNum).map(_ => 0.U.asTypeOf(new uOp)))
    )
    commit0_results_o := Mux(
        commit0_handle_done,
        commit0_results,
        VecInit((0 until bankNum).map(_ => 0.U(p(DATA_WIDTH).W)))
    )
    commit0_flushPCs_o := Mux(
        commit0_handle_done,
        commit0_flushPCs_o0,
        VecInit((0 until bankNum).map(_ => 0.U(p(ADDR_WIDTH).W)))
    )
    commit0_exceptions_o := Mux(
        commit0_handle_done,
        commit0_exceptions_o0,
        VecInit((0 until bankNum).map(_ => 0.U(p(EXCEPTION_WIDTH).W)))
    )
    // commit0 deal with csr write and change exception type, judge headPtr reset
    // commit0 exception will not influence commit1's working, but commit_redirect,headPtr,robReadPtr 
    val commit1_uops = RegNext(commit0_uops_o)
    val commit1_valid_mask = RegNext(commit0_valid_mask_o)
    val commit1_has_exception = RegNext(commit0_has_exception_o && commit0_handle_done)
    val commit1_exception_idx = RegNext(commit0_min_exception_idx)
    dontTouch(commit1_exception_idx)
    val commit1_exceptions = RegNext(commit0_exceptions_o)
    val commit1_flushPCs = RegNext(commit0_flushPCs_o)
    val commit1_results = RegNext(commit0_results_o)

    val commit1_allow_commit = WireInit(false.B)
    commit1_allow_commit := commit1_valid_mask.asUInt.orR

    // redirect gen
    io.commit_redirect.valid := commit1_has_exception && commit1_allow_commit
    io.commit_redirect.bits.flush := commit1_has_exception && commit1_allow_commit
    io.commit_redirect.bits.flush_pc := commit1_flushPCs(commit1_exception_idx)
    io.commit_redirect.bits.rasTopPtr := 
        commit1_uops(commit1_exception_idx).branchPredInfo.rasTopPtr
    io.commit_redirect.bits.isCall := 
        commit1_uops(commit1_exception_idx).branchPredInfo.isCall
    io.commit_redirect.bits.isReturn := 
        commit1_uops(commit1_exception_idx).branchPredInfo.isReturn
    io.commit_redirect.bits.pc := commit1_uops(commit1_exception_idx).pc
    io.commit_redirect.bits.redirectIdx := commit1_exception_idx

    // ftq release gen
    io.ftq_release_reqs.valid := commit1_allow_commit && 
        Cat((0 until p(FETCH_WIDTH)).map(
            i => commit1_uops(i).branchPredInfo.isBranch
        )).orR
    
    for(i <- 0 until p(FETCH_WIDTH)) {
        io.ftq_release_reqs.bits(i).valid := commit1_uops(i).valid
        io.ftq_release_reqs.bits(i).FTQId := commit1_uops(i).FTQId
    }

    // load raw harvard gen
    val load_raw_harvard_valids = VecInit((0 until p(LDU_NUM)).map(i =>
        io.commit1_load_raw_harvards_i(i).valid && commit1_valid_mask(i)
    ))

    val load_raw_harvard_minIdx = PriorityEncoder(load_raw_harvard_valids)
    val has_load_raw_harvard = load_raw_harvard_valids.asUInt.orR

    io.commit1_load_raw_harvards.valid := has_load_raw_harvard && commit1_allow_commit
    io.commit1_load_raw_harvards.bits.valid := has_load_raw_harvard && commit1_allow_commit
    io.commit1_load_raw_harvards.bits.loadPC := io.commit1_load_raw_harvards_i(load_raw_harvard_minIdx).loadPC
    io.commit1_load_raw_harvards.bits.storePC := io.commit1_load_raw_harvards_i(load_raw_harvard_minIdx).storePC
    io.commit1_load_raw_harvards.bits.ldRobLoc := io.commit1_load_raw_harvards_i(load_raw_harvard_minIdx).ldRobLoc

    // freeRegId/freeRobId/RATCommit update
    for(i <- 0 until bankNum) {
        io.rat_commit_update(i).areg := commit1_uops(i).rd
        io.rat_commit_update(i).preg := commit1_uops(i).pd
        io.rat_commit_update(i).valid := 
            commit1_uops(i).HasRd && commit1_allow_commit && commit1_valid_mask(i) &&
            (!commit1_has_exception || (
                commit1_has_exception && commit1_exception_idx >= i.U && 
                io.commit_redirect.bits.flush_pc =/= commit1_uops(i).pc // valid itself
            ))            

        io.freeRegIdBufferUpdate.bits(i).preg := commit1_uops(i).old_pd
        io.freeRegIdBufferUpdate.bits(i).valid := 
            commit1_uops(i).HasOldPd && commit1_uops(i).HasRd && commit1_allow_commit && commit1_valid_mask(i) &&
            (!commit1_has_exception || (
                commit1_has_exception && commit1_exception_idx >= i.U && 
                io.commit_redirect.bits.flush_pc =/= commit1_uops(i).pc // valid itself
            ))

        io.freeRobIdBufferUpdate(i).robId := commit1_uops(i).rob_id
        io.freeRobIdBufferUpdate(i).valid := 
            commit1_uops(i).valid && commit1_allow_commit && !commit1_has_exception
    }

    io.freeRegIdBufferUpdate.valid := Cat((0 until bankNum).map(
        i => io.freeRegIdBufferUpdate.bits(i).valid
    )).orR

    // checkpoint deq
    io.commit1_has_checkpoint := 
        commit1_allow_commit && commit1_uops.map(
            uop => uop.opcode === OpcodeVal.BEQ ||
            uop.opcode === OpcodeVal.LB ||
            uop.opcode === OpcodeVal.SB ||
            uop.opcode === OpcodeVal.JALR ||
            uop.opcode === OpcodeVal.JAL
        ).reduce(_||_)
    
    // commit api impl
    if(p(SIM_FLAG)) {
        val commit_api = Module(new CommitAPI)
        commit_api.io.allow_commit := commit1_allow_commit
        commit_api.io.valids := Mux(
            commit1_allow_commit, 
            VecInit((0 until p(FETCH_WIDTH)).map(
                i => Mux(
                    (i.U <= commit1_exception_idx && commit1_has_exception) || 
                    !commit1_has_exception, 
                    commit1_valid_mask(i), false.B
                )
            )),
            VecInit((0 until p(FETCH_WIDTH)).map(_ => false.B))
        )
        commit_api.io.pcs := Mux(
            commit1_allow_commit, 
            VecInit(commit1_uops.map(_.pc)),
            VecInit((0 until p(FETCH_WIDTH)).map(_ => 0.U(p(ADDR_WIDTH).W)))
        )    
        commit_api.io.rds := Mux(
            commit1_allow_commit, 
            VecInit(commit1_uops.map(_.rd)),
            VecInit((0 until p(FETCH_WIDTH)).map(_ => 0.U(p(AREG_WIDTH).W)))
        )
        commit_api.io.hasrds := Mux(
            commit1_allow_commit, 
            VecInit(commit1_uops.map(_.HasRd)),
            VecInit((0 until p(FETCH_WIDTH)).map(_ => false.B))
        )
        commit_api.io.results := Mux(
            commit1_allow_commit,
            commit1_results,
            VecInit((0 until p(FETCH_WIDTH)).map(_ => 0.U(p(DATA_WIDTH).W)))
        )
    }
    // rob headPtr/robReadPtr/state change
    when(commit0_has_exception_o && commit0_handle_done) {
        headPtr := 0.U
        robReadPtr := 0.U
    }
    .otherwise {
        headPtr := headPtr + 
            (commit0_handle_done && state === normal).asUInt
        robReadPtr := headPtr +
            (commit0_handle_done && state === normal).asUInt            
    }

    // redirect msg send all at flush state
    // save rdy signals
    val ftq_release_valid = RegInit(false.B)
    val ftq_release_rdy = RegInit(false.B)
    val load_raw_harvard_rdy = RegInit(false.B)
    val commit_redirect_rdy = RegInit(false.B)

    when(state === flush) {
        ftq_release_rdy := ftq_release_rdy | io.ftq_release_reqs.ready
        load_raw_harvard_rdy := load_raw_harvard_rdy | io.commit1_load_raw_harvards.ready
        commit_redirect_rdy := commit_redirect_rdy | io.commit_redirect.ready
    }
    .otherwise {
        ftq_release_rdy := false.B
        load_raw_harvard_rdy := false.B
        commit_redirect_rdy := false.B 
        ftq_release_valid := io.ftq_release_reqs.valid      
    }    

    switch(state) {
        is(normal) {
            state := Mux(commit0_has_exception_o && commit0_handle_done, flush, normal)
        }
        is(flush) {
            // to do, change to normal
            state := Mux(
                (
                    (ftq_release_rdy && ftq_release_valid) || 
                    !ftq_release_valid
                ) &&
                load_raw_harvard_rdy && 
                commit_redirect_rdy,
                normal, state
            )
        }
    }

    tailPtr := Mux(
        commit0_has_exception_o && commit0_handle_done,
        0.U,
        Mux(canEnq && dispatch_valid, tailPtr + 1.U, tailPtr)
    )

    // flush rdybank/isLoad/isStore/hasExceptionBanks
    for(b <- 0 until bankNum) {
        when(commit1_has_exception) {
            rdyBanks(b) := 0.U
            isLoadBanks(b) := 0.U
            isStoreBanks(b) := 0.U
            hasExceptionBanks(b) := 0.U
        }
    }

    // flush csr writer busy/id table
    for(i <- 0 until p(CSR_COUNT)) {
        when(commit1_has_exception) {
            csr_writer_id_table(i) := 0.U
            csr_writer_busy_table(i) := false.B
        }
    }
}

