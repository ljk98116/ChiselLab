package MyCPU.backend

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

// enq -> select(use last newest issue queue state)
class IssueStages(implicit p: Parameters) extends Module {
    val io = IO(new Bundle {
        val flush = Input(Bool())
        val rob_state = Input(Bool())

        val ldu_uops = Input(Vec(p(FETCH_WIDTH), new uOp))
        val stu_uops = Input(Vec(p(FETCH_WIDTH), new uOp))
        val alu_uops = Input(Vec(p(FETCH_WIDTH), new uOp))
        val sys_uops = Input(Vec(p(FETCH_WIDTH), new uOp))
        val mult_uops = Input(Vec(p(FETCH_WIDTH), new uOp))
        val div_uops = Input(Vec(p(FETCH_WIDTH), new uOp))
        val rem_uops = Input(Vec(p(FETCH_WIDTH), new uOp))

        val stall_alu_iqs = Input(Vec(p(ALU_NUM), Bool()))
        val stall_ldu_iqs = Input(Vec(p(LDU_NUM), Bool()))
        val stall_stu_iqs = Input(Vec(p(STU_NUM), Bool()))
        val stall_sys_iqs = Input(Vec(p(SYS_ALU_NUM), Bool()))
        val stall_mult_iqs = Input(Vec(p(MULT_NUM), Bool()))
        val stall_div_iqs = Input(Vec(p(DIV_NUM), Bool()))
        val stall_rem_iqs = Input(Vec(p(DIV_NUM), Bool()))

        val issue0_stall = Output(Bool())
        
        // load / store reached rob top
        val loadQueueRobEnable = Input(Vec(p(FETCH_WIDTH), new LoadQueueEnable))
        val storeQueueRobEnable = Input(Vec(p(FETCH_WIDTH), new StoreQueueEnable))

		val csr_readable_check_reqs = Output(Vec(p(SYSIQ_SIZE), new CSRRDAbleCheckReq))
		val csr_readable_check_resps = Input(Vec(p(SYSIQ_SIZE), new CSRRDAbleCheckResp))
        
        val busyTableVec = Input(UInt((1 << p(PREG_WIDTH)).W))

        val ldu_items = Output(Vec(p(LDU_NUM), new LDUIQEntry))
        val stu_items = Output(Vec(p(STU_NUM), new STUIQEntry))
        val alu_items = Output(Vec(p(ALU_NUM), new ALUIQEntry))
        val sys_items = Output(Vec(p(SYS_ALU_NUM), new SYSIQEntry))
        val mult_items = Output(Vec(p(MULT_NUM), new ALUIQEntry))
        val div_items = Output(Vec(p(DIV_NUM), new ALUIQEntry))
        val rem_items = Output(Vec(p(DIV_NUM), new ALUIQEntry))
    })

    val alu_iq = Module(new ALUIQ)
    val mult_iq = Module(new MultIQ)
    val div_iq = Module(new DivIQ)
    val rem_iq = Module(new DivIQ)

    val ldu_iq = Module(new LoadQueue)
    val stu_iq = Module(new StoreQueue)
    val sys_iq = Module(new SYSIQ)

    val wakeup_queue = Module(new WakeUpQueue)

    wakeup_queue.io.flush := io.flush
    wakeup_queue.io.alu_iq_outputs := alu_iq.io.aluiq_o
    wakeup_queue.io.mult_iq_outputs := mult_iq.io.aluiq_o
    wakeup_queue.io.sys_iq_outputs := sys_iq.io.sysiq_o

    alu_iq.io.flush := io.flush
    alu_iq.io.stalls := io.stall_alu_iqs
    alu_iq.io.busytableVec := io.busyTableVec
    alu_iq.io.alu_uops := PipeReg(io.alu_uops, io.issue0_stall, io.flush)
    alu_iq.io.wakeup_signals := wakeup_queue.io.wakeup_signals
    alu_iq.io.rob_state := io.rob_state

    mult_iq.io.flush := io.flush
    mult_iq.io.stalls := io.stall_mult_iqs
    mult_iq.io.busytableVec := io.busyTableVec
    mult_iq.io.alu_uops := PipeReg(io.mult_uops, io.issue0_stall, io.flush)
    mult_iq.io.wakeup_signals := wakeup_queue.io.wakeup_signals
    mult_iq.io.rob_state := io.rob_state

    div_iq.io.flush := io.flush
    div_iq.io.stalls := io.stall_div_iqs
    div_iq.io.busytableVec := io.busyTableVec
    div_iq.io.alu_uops := PipeReg(io.div_uops, io.issue0_stall, io.flush)
    div_iq.io.wakeup_signals := wakeup_queue.io.wakeup_signals
    div_iq.io.rob_state := io.rob_state

    rem_iq.io.flush := io.flush
    rem_iq.io.stalls := io.stall_rem_iqs
    rem_iq.io.busytableVec := io.busyTableVec
    rem_iq.io.alu_uops := PipeReg(io.rem_uops, io.issue0_stall, io.flush)
    rem_iq.io.wakeup_signals := wakeup_queue.io.wakeup_signals  
    rem_iq.io.rob_state := io.rob_state  

    ldu_iq.io.flush := io.flush
    ldu_iq.io.stalls := io.stall_ldu_iqs
    ldu_iq.io.busytableVec := io.busyTableVec
    ldu_iq.io.ldu_uops := PipeReg(io.ldu_uops, io.issue0_stall, io.flush)
    ldu_iq.io.wakeup_signals := wakeup_queue.io.wakeup_signals
    ldu_iq.io.ldRobEnable := io.loadQueueRobEnable
    ldu_iq.io.stRobEnable := io.storeQueueRobEnable

    stu_iq.io.flush := io.flush
    stu_iq.io.stalls := io.stall_stu_iqs
    stu_iq.io.busyTableVec := io.busyTableVec
    stu_iq.io.store_uops := PipeReg(io.stu_uops, io.issue0_stall, io.flush)
    stu_iq.io.wakeup_signals := wakeup_queue.io.wakeup_signals
    stu_iq.io.robEnable := io.storeQueueRobEnable

    sys_iq.io.flush := io.flush
    sys_iq.io.stalls := io.stall_sys_iqs
    sys_iq.io.busytableVec := io.busyTableVec
    sys_iq.io.sys_uops := PipeReg(io.sys_uops, io.issue0_stall, io.flush)
    sys_iq.io.wakeup_signals := wakeup_queue.io.wakeup_signals
    sys_iq.io.rob_state := io.rob_state
    
    io.csr_readable_check_reqs := sys_iq.io.csr_readable_check_reqs
    sys_iq.io.csr_readable_check_resps := io.csr_readable_check_resps

    io.alu_items := alu_iq.io.aluiq_o
    io.ldu_items := ldu_iq.io.lduiq_o
    io.stu_items := stu_iq.io.issueItems
    io.sys_items := sys_iq.io.sysiq_o
    io.mult_items := mult_iq.io.aluiq_o
    io.div_items := div_iq.io.aluiq_o
    io.rem_items := rem_iq.io.aluiq_o

    io.issue0_stall := 
        alu_iq.io.issue0_stall || ldu_iq.io.issue0_stall || 
        stu_iq.io.issue0_stall || sys_iq.io.issue0_stall ||
        mult_iq.io.issue0_stall || div_iq.io.issue0_stall ||
        rem_iq.io.issue0_stall
}