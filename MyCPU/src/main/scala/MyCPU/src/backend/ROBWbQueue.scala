package MyCPU.backend

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

// per unit wb wait queue
// can impl as lutram to reduce area
class UnitROBWbQueue[T <: Data, T1 <: Data](size: Int, gen: T, gen1: T1)(implicit p: Parameters) extends Module {
    val ptrWidth = log2Ceil(size)
    val totalWritePorts = p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + p(MULT_NUM) +
        p(DIV_NUM) * 2
    val bankNum = p(FETCH_WIDTH)
    val bankBits = logCeil(bankNum)

    assert(gen.typeName == (new ALUResult).typeName ||
        gen.typeName == (new LDUResult).typeName ||
        gen.typeName == (new SysResult).typeName
    )

    val io = IO(new Bundle {
        val flush = Input(Bool())
        val enq = Input(gen)
        val canEnq = Output(Bool())
        val deq = Output(gen1)
        val canDeq = Input(Bool()) // RR controls deq
    })

    val headPtr = RegInit(0.U(ptrWidth.W))
    val tailPtr = RegInit(0.U(ptrWidth.W))

    def valid(x: T): Bool = {
      if(gen.typeName == (new ALUResult).typeName) return x.asTypeOf(new ALUResult).valid
      else if(gen.typeName == (new LDUResult).typeName) return x.asTypeOf(new LDUResult).valid
      else if(gen.typeName == (nidx1ew SysResult).typeName) return x.asTypeOf(new SysResult).valid
      return false.B
    }

    def HasRd(x: T): Bool = {
      if(gen.typeName == (new ALUResult).typeName) return x.asTypeOf(new ALUResult).HasRd
      else if(gen.typeName == (new LDUResult).typeName) return x.asTypeOf(new LDUResult).HasRd
      else if(gen.typeName == (new SysResult).typeName) return x.asTypeOf(new SysResult).HasRd
      return false.B
    }

    def HasPredErr(x: T): Bool = {
      if(gen.typeName == (new ALUResult).typeName) return x.asTypeOf(new ALUResult).hasPredErr
      else if(gen.typeName == (new SysResult).typeName) return x.asTypeOf(new SysResult).hasPredErr
      return false.B
    }

    def flush_pc(x: T): UInt = {
      if(x.typeName == (new ALUResult).typeName) return x.asTypeOf(new ALUResult).flush_pc
      else if(x.typeName == (new LDUResult).typeName) return x.asTypeOf(new LDUResult).flush_pc
      else if(x.typeName == (new SysResult).typeName) return x.asTypeOf(new SysResult).flush_pc
      return 0.U
    }

    def robLoc(x: T): UInt = {
      if(x.typeName == (new ALUResult).typeName) return x.asTypeOf(new ALUResult).robLoc
      else if(x.typeName == (new LDUResult).typeName) return x.asTypeOf(new LDUResult).robLoc
      else if(x.typeName == (new SysResult).typeName) return x.asTypeOf(new SysResult).robLoc
      return 0.U
    }

    def result(x: T): UInt = {
      if(x.typeName == (new ALUResult).typeName) return x.asTypeOf(new ALUResult).result
      else if(x.typeName == (new LDUResult).typeName) return x.asTypeOf(new LDUResult).result
      else if(x.typeName == (new SysResult).typeName) return x.asTypeOf(new SysResult).result
      return 0.U
    }

    if(
        gen.typeName == (new ALUResult).typeName ||
        gen.typeName == (new LDUResult).typeName ||
        gen.typeName == (new SysResult).typeName
    ) {
        val waitQueue = Module(new LUTRAMImpl(size, gen, name))   
        
        waitQueue.io.en := !(reset.asBool)
        waitQueue.io.wen := false.B
        waitQueue.io.raddr := headPtr
        waitQueue.io.waddr := 0.U
        waitQueue.io.wdata := 0.U
        waitQueue.io.mask := ~(0.U)(gen.getWidth.W)

        val deq = WireInit(0.U.asTypeOf(gen1))
        val item = waitQueue.io.rdata.asTypeOf(gen)

        if(deq.typeName == (new ROBTargetUpdateInfo).typeName) {
          deq.asTypeOf(new ROBTargetUpdateInfo).valid := valid(item)
          deq.asTypeOf(new ROBTargetUpdateInfo).robLoc := robLoc(item)
          deq.asTypeOf(new ROBTargetUpdateInfo).flush_pc := flush_pc(item)
        } else if(deq.typeName == (new ROBRdyUpdateInfo).typeName) {
          deq.asTypeOf(new ROBRdyUpdateInfo).valid := valid(item)
          deq.asTypeOf(new ROBRdyUpdateInfo).robLoc := robLoc(item)
          deq.asTypeOf(new ROBRdyUpdateInfo).rdy := valid(item)
        } else if(deq.typeName == (new ROBExceptionUpdateInfo).typeName) {
          deq.asTypeOf(new ROBExceptionUpdateInfo).valid := valid(item)
          deq.asTypeOf(new ROBExceptionUpdateInfo).robLoc := robLoc(item)
          // to do
        } else if(deq.typeName == (new ROBResultUpdateInfo).typeName) {
          deq.asTypeOf(new ROBResultUpdateInfo).valid := valid(item) && HasRd(item)
          deq.asTypeOf(new ROBResultUpdateInfo).robLoc := robLoc(item)
          deq.asTypeOf(new ROBResultUpdateInfo).result := result(item)
        } else if(deq.typeName == (new ROBHasPredErrUpdateInfo).typeName) {
          deq.asTypeOf(new ROBHasPredErrUpdateInfo).valid := valid(item)
          deq.asTypeOf(new ROBHasPredErrUpdateInfo).robLoc := robLoc(item)
          deq.asTypeOf(new ROBHasPredErrUpdateInfo).hasPredErr := HasPredErr(item)
        }

        val deqItem = WireInit(0.U.asTypeOf(gen1))
        deqItem := Mux(headPtr =/= tailPtr, deq, 0.U.asTypeOf(gen1))

        io.deq := deqItem
        io.canEnq := (tailPtr + 1.U) =/= headPtr

        when(io.canEnq && valid(io.enq)) {
            waitQueue.io.wen := true.B
            waitQueue.io.waddr := tailPtr
            waitQueue.io.wdata := io.enq.asUInt
            waitQueue.io.mask := ~(0.U)(gen.getWidth.W)
        }

        headPtr := Mux(io.flush, 0.U, headPtr + (io.canDeq && headPtr =/= tailPtr))
        tailPtr := Mux(io.flush, 0.U, tailPtr + (io.canEnq && valid(io.enq)))
    }

}
// use skid buffer to implement ROB write back queue
// size is per unit queue size
class ROBWbQueue(size: Int)(implicit p: Parameters) extends Module {
  val io = IO(new Bundle {
    val flush = Input(Bool())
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

    val rdyUpdateInfos = Output(Vec(p(FETCH_WIDTH), new ROBRdyUpdateInfo))
    val flushPCUpdateInfos = Output(Vec(p(FETCH_WIDTH), new ROBTargetUpdateInfo))
    val hasPredErrUpdateInfos = Output(Vec(p(FETCH_WIDTH), new ROBHasPredErrUpdateInfo))
    val resultUpdateInfos = Output(Vec(p(FETCH_WIDTH), new ROBResultUpdateInfo))
    val exceptionUpdateInfos = Output(Vec(p(FETCH_WIDTH), new ROBExceptionUpdateInfo))
  })

  val rdyQueueNum = p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + p(MULT_NUM) + p(DIV_NUM) * 2
  val flushPCQueueNum = rdyQueueNum
  val hasPredErrQueueNum = p(ALU_NUM) + p(SYS_ALU_NUM)
  val resultQueueNum = rdyQueueNum
  val exceptionQueueNum = rdyQueueNum

  val rdyWaitQueues = Seq.tabulate(rdyQueueNum)(
    q => {
      if(q < p(ALU_NUM)) {
        Module(new UnitROBWbQueue(4, new ALUResult, new ROBRdyUpdateInfo))
      }
      else if(q < p(ALU_NUM) + p(LDU_NUM)) {
        Module(new UnitROBWbQueue(4, new LDUResult, new ROBRdyUpdateInfo))
      }
      else if(q < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM)) {
        Module(new UnitROBWbQueue(4, new SysResult, new ROBRdyUpdateInfo))
      }
      else {
        Module(new UnitROBWbQueue(4, new ALUResult, new ROBRdyUpdateInfo))
      }
    }
  )

  val flushPCWaitQueues = Seq.tabulate(flushPCQueueNum)(
    q => {
      if(q < p(ALU_NUM)) {
        Module(new UnitROBWbQueue(4, new ALUResult, new ROBTargetUpdateInfo))
      }
      else if(q < p(ALU_NUM) + p(LDU_NUM)) {
        Module(new UnitROBWbQueue(4, new LDUResult, new ROBTargetUpdateInfo))
      }
      else if(q < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM)) {
        Module(new UnitROBWbQueue(4, new SysResult, new ROBTargetUpdateInfo))
      }
      else {
        Module(new UnitROBWbQueue(4, new ALUResult, new ROBTargetUpdateInfo))
      }
    }
  )

  val hasPredErrWaitQueues = Seq.tabulate(hasPredErrQueueNum)(
    q => {
      if(q < p(ALU_NUM)) {
        Module(new UnitROBWbQueue(4, new ALUResult, new ROBHasPredErrUpdateInfo))
      }
      else {
        Module(new UnitROBWbQueue(4, new SysResult, new ROBHasPredErrUpdateInfo))
      }
    }
  )

  val resultWaitQueues = Seq.tabulate(resultQueueNum)(
    q => {
      if(q < p(ALU_NUM)) {
        Module(new UnitROBWbQueue(4, new ALUResult, new ROBResultUpdateInfo))
      }
      else if(q < p(ALU_NUM) + p(LDU_NUM)) {
        Module(new UnitROBWbQueue(4, new LDUResult, new ROBResultUpdateInfo))
      }
      else if(q < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM)) {
        Module(new UnitROBWbQueue(4, new SysResult, new ROBResultUpdateInfo))
      }
      else {
        Module(new UnitROBWbQueue(4, new ALUResult, new ROBResultUpdateInfo))
      }
    }
  )

  val exceptionWaitQueues = Seq.tabulate(exceptionQueueNum)(
    q => {
      if(q < p(ALU_NUM)) {
        Module(new UnitROBWbQueue(4, new ALUResult, new ROBExceptionUpdateInfo))
      }
      else if(q < p(ALU_NUM) + p(LDU_NUM)) {
        Module(new UnitROBWbQueue(4, new LDUResult, new ROBExceptionUpdateInfo))
      }
      else if(q < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM)) {
        Module(new UnitROBWbQueue(4, new SysResult, new ROBExceptionUpdateInfo))
      }
      else {
        Module(new UnitROBWbQueue(4, new ALUResult, new ROBExceptionUpdateInfo))
      }
    }
  )  


  // connect inputs
  for(i <- 0 until rdyQueueNum) {
    rdyWaitQueues(i).io.flush := io.flush
    if(i < p(ALU_NUM)) {
      rdyWaitQueues(i).io.enq := io.aluResult(i)
    }
    else if(i < p(ALU_NUM) + p(LDU_NUM)) {
      val idx = i - p(ALU_NUM)
      rdyWaitQueues(i).io.enq := io.lduResult(idx)
    }
    else if(i < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM)) {
      val idx = i - p(ALU_NUM) - p(LDU_NUM)
      rdyWaitQueues(i).io.enq := io.sysResult(idx)
    }
    else if(i < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + p(MULT_NUM)) {
      val idx = i - p(ALU_NUM) - p(LDU_NUM) - p(SYS_ALU_NUM)
      rdyWaitQueues(i).io.enq := io.multResult(idx)      
    }
    else if(i < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + p(MULT_NUM) + p(DIV_NUM)) {
      val idx = i - p(ALU_NUM) - p(LDU_NUM) - p(MULT_NUM) - p(SYS_ALU_NUM)
      rdyWaitQueues(i).io.enq := io.divResult(idx)      
    }
    else {
      val idx = i - p(ALU_NUM) - p(LDU_NUM) - p(SYS_ALU_NUM) - p(MULT_NUM) - p(DIV_NUM)
      rdyWaitQueues(i).io.enq := io.remResult(idx)
    }
  }

  for(i <- 0 until flushPCQueueNum) {
    flushPCWaitQueues(i).io.flush := io.flush
    if(i < p(ALU_NUM)) {
      flushPCWaitQueues(i).io.enq := io.aluResult(i)
    }
    else if(i < p(ALU_NUM) + p(LDU_NUM)) {
      val idx = i - p(ALU_NUM)
      flushPCWaitQueues(i).io.enq := io.lduResult(idx)
    }
    else if(i < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM)) {
      val idx = i - p(ALU_NUM) - p(LDU_NUM)
      flushPCWaitQueues(i).io.enq := io.sysResult(idx)
    }
    else if(i < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + p(MULT_NUM)) {
      val idx = i - p(ALU_NUM) - p(LDU_NUM) - p(SYS_ALU_NUM)
      flushPCWaitQueues(i).io.enq := io.multResult(idx)      
    }
    else if(i < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + p(MULT_NUM) + p(DIV_NUM)) {
      val idx = i - p(ALU_NUM) - p(LDU_NUM) - p(MULT_NUM) - p(SYS_ALU_NUM)
      flushPCWaitQueues(i).io.enq := io.divResult(idx)      
    }
    else {
      val idx = i - p(ALU_NUM) - p(LDU_NUM) - p(SYS_ALU_NUM) - p(MULT_NUM) - p(DIV_NUM)
      flushPCWaitQueues(i).io.enq := io.remResult(idx)
    }
  }

  for(i <- 0 until hasPredErrQueueNum) {
    hasPredErrWaitQueues(i).io.flush := io.flush
    if(i < p(ALU_NUM)) {
      hasPredErrWaitQueues(i).io.enq := io.aluResult(i)
    }
    else {
      val idx = i - p(ALU_NUM)
      hasPredErrWaitQueues(i).io.enq := io.sysResult(idx)
    }
  }

  for(i <- 0 until resultQueueNum) {
    resultWaitQueues(i).io.flush := io.flush
    if(i < p(ALU_NUM)) {
      resultWaitQueues(i).io.enq := io.aluResult(i)
    }
    else if(i < p(ALU_NUM) + p(LDU_NUM)) {
      val idx = i - p(ALU_NUM)
      resultWaitQueues(i).io.enq := io.lduResult(idx)
    }
    else if(i < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM)) {
      val idx = i - p(ALU_NUM) - p(LDU_NUM)
      resultWaitQueues(i).io.enq := io.sysResult(idx)
    }
    else if(i < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + p(MULT_NUM)) {
      val idx = i - p(ALU_NUM) - p(LDU_NUM) - p(SYS_ALU_NUM)
      resultWaitQueues(i).io.enq := io.multResult(idx)      
    }
    else if(i < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + p(MULT_NUM) + p(DIV_NUM)) {
      val idx = i - p(ALU_NUM) - p(LDU_NUM) - p(MULT_NUM) - p(SYS_ALU_NUM)
      resultWaitQueues(i).io.enq := io.divResult(idx)      
    }
    else {
      val idx = i - p(ALU_NUM) - p(LDU_NUM) - p(SYS_ALU_NUM) - p(MULT_NUM) - p(DIV_NUM)
      resultWaitQueues(i).io.enq := io.remResult(idx)
    }
  }

  for(i <- 0 until exceptionQueueNum) {
    exceptionWaitQueues(i).io.flush := io.flush
    if(i < p(ALU_NUM)) {
      exceptionWaitQueues(i).io.enq := io.aluResult(i)
    }
    else if(i < p(ALU_NUM) + p(LDU_NUM)) {
      val idx = i - p(ALU_NUM)
      exceptionWaitQueues(i).io.enq := io.lduResult(idx)
    }
    else if(i < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM)) {
      val idx = i - p(ALU_NUM) - p(LDU_NUM)
      exceptionWaitQueues(i).io.enq := io.sysResult(idx)
    }
    else if(i < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + p(MULT_NUM)) {
      val idx = i - p(ALU_NUM) - p(LDU_NUM) - p(SYS_ALU_NUM)
      exceptionWaitQueues(i).io.enq := io.multResult(idx)      
    }
    else if(i < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + p(MULT_NUM) + p(DIV_NUM)) {
      val idx = i - p(ALU_NUM) - p(LDU_NUM) - p(MULT_NUM) - p(SYS_ALU_NUM)
      exceptionWaitQueues(i).io.enq := io.divResult(idx)      
    }
    else {
      val idx = i - p(ALU_NUM) - p(LDU_NUM) - p(SYS_ALU_NUM) - p(MULT_NUM) - p(DIV_NUM)
      exceptionWaitQueues(i).io.enq := io.remResult(idx)
    }
  }

  // rr select 
  val canRdyDeqs = WireInit(VecInit(
    Seq.fill(rdyQueueNum)(false.B)
  ))
  val canFlushPCDeqs = WireInit(VecInit(
    Seq.fill(flushPCQueueNum)(false.B)
  ))
  val canHasPredErrDeqs = WireInit(VecInit(
    Seq.fill(hasPredErrQueueNum)(false.B)
  ))
  val canResultDeqs = WireInit(VecInit(
    Seq.fill(resultQueueNum)(false.B)
  ))
  val canExceptionDeqs = WireInit(VecInit(
    Seq.fill(exceptionQueueNum)(false.B)
  ))

  val rdyDeqs = rdyWaitQueues.map(_.io.deq)
  val flushPCDeqs = flushPCWaitQueues.map(_.io.deq)
  val hasPredErrDeqs = hasPredErrWaitQueues.map(_.io.deq)
  val resultDeqs = resultWaitQueues.map(_.io.deq)
  val exceptionDeqs = exceptionWaitQueues.map(_.io.deq)

  for(b <- 0 until p(FETCH_WIDTH)) {
    val rrCnt = RegInit(0.U(log2Ceil(rdyQueueNum).W))
    val deqBankIds = rdyDeqs.map(_.robLoc(bankBits - 1, 0))
    val deqValids = rdyDeqs.map(_.valid)

    val bankHitMask = VecInit((0 until rdyQueueNum).map(
      i => deqBankIds(i) === b.U && deqValids(i)
    ))

    val rrBankHitMask = (bankHitMask.asUInt >> rrCnt) | ((bankHitMask.asUInt & ((1.U << rrCnt) - 1.U)) << (rdyQueueNum.U - rrCnt))
    val hasBankHit = bankHitMask.asUInt.orR
    val rrBankHitIndex = (PriorityEncoder(rrBankHitMask) +& rrCnt)(log2Ceil(rdyQueueNum) - 1, 0)

    io.rdyUpdateInfos(b) := Mux(hasBankHit, deqs(rrBankHitIndex), 0.U.asTypeOf(new ROBRdyUpdateInfo))

    canRdyDeqs(rrBankHitIndex) := hasBankHit

    rrCnt := Mux(hasBankHit, rrCnt + 1.U, 0.U)    
  }

  for(b <- 0 until p(FETCH_WIDTH)) {
    val rrCnt = RegInit(0.U(log2Ceil(flushPCQueueNum).W))
    val deqBankIds = flushPCDeqs.map(_.robLoc(bankBits - 1, 0))
    val deqValids = flushPCDeqs.map(_.valid)

    val bankHitMask = VecInit((0 until flushPCQueueNum).map(
      i => deqBankIds(i) === b.U && deqValids(i)
    ))

    val rrBankHitMask = (bankHitMask.asUInt >> rrCnt) | ((bankHitMask.asUInt & ((1.U << rrCnt) - 1.U)) << (flushPCQueueNum.U - rrCnt))
    val hasBankHit = bankHitMask.asUInt.orR
    val rrBankHitIndex = (PriorityEncoder(rrBankHitMask) +& rrCnt)(log2Ceil(flushPCQueueNum) - 1, 0)

    io.flushPCUpdateInfos(b) := Mux(hasBankHit, deqs(rrBankHitIndex), 0.U.asTypeOf(new ROBTargetUpdateInfo))

    canFlushPCDeqs(rrBankHitIndex) := hasBankHit

    rrCnt := Mux(hasBankHit, rrCnt + 1.U, 0.U)    
  }  

  for(b <- 0 until p(FETCH_WIDTH)) {
    val rrCnt = RegInit(0.U(log2Ceil(hasPredErrQueueNum).W))
    val deqBankIds = hasPredErrDeqs.map(_.robLoc(bankBits - 1, 0))
    val deqValids = hasPredErrDeqs.map(_.valid)

    val bankHitMask = VecInit((0 until hasPredErrQueueNum).map(
      i => deqBankIds(i) === b.U && deqValids(i)
    ))

    val rrBankHitMask = (bankHitMask.asUInt >> rrCnt) | ((bankHitMask.asUInt & ((1.U << rrCnt) - 1.U)) << (hasPredErrQueueNum.U - rrCnt))
    val hasBankHit = bankHitMask.asUInt.orR
    val rrBankHitIndex = (PriorityEncoder(rrBankHitMask) +& rrCnt)(log2Ceil(hasPredErrQueueNum) - 1, 0)

    io.hasPredErrUpdateInfos(b) := Mux(hasBankHit, deqs(rrBankHitIndex), 0.U.asTypeOf(new ROBHasPredErrUpdateInfo))

    canHasPredErrDeqs(rrBankHitIndex) := hasBankHit

    rrCnt := Mux(hasBankHit, rrCnt + 1.U, 0.U)    
  }  

  for(b <- 0 until p(FETCH_WIDTH)) {
    val rrCnt = RegInit(0.U(log2Ceil(resultQueueNum).W))
    val deqBankIds = resultDeqs.map(_.robLoc(bankBits - 1, 0))
    val deqValids = resultDeqs.map(_.valid)

    val bankHitMask = VecInit((0 until resultQueueNum).map(
      i => deqBankIds(i) === b.U && deqValids(i)
    ))

    val rrBankHitMask = (bankHitMask.asUInt >> rrCnt) | ((bankHitMask.asUInt & ((1.U << rrCnt) - 1.U)) << (resultQueueNum.U - rrCnt))
    val hasBankHit = bankHitMask.asUInt.orR
    val rrBankHitIndex = (PriorityEncoder(rrBankHitMask) +& rrCnt)(log2Ceil(resultQueueNum) - 1, 0)

    io.resultUpdateInfos(b) := Mux(hasBankHit, deqs(rrBankHitIndex), 0.U.asTypeOf(new ROBResultUpdateInfo))

    canResultDeqs(rrBankHitIndex) := hasBankHit

    rrCnt := Mux(hasBankHit, rrCnt + 1.U, 0.U)    
  }  

  for(b <- 0 until p(FETCH_WIDTH)) {
    val rrCnt = RegInit(0.U(log2Ceil(exceptionQueueNum).W))
    val deqBankIds = exceptionDeqs.map(_.robLoc(bankBits - 1, 0))
    val deqValids = exceptionDeqs.map(_.valid)

    val bankHitMask = VecInit((0 until exceptionQueueNum).map(
      i => deqBankIds(i) === b.U && deqValids(i)
    ))

    val rrBankHitMask = (bankHitMask.asUInt >> rrCnt) | ((bankHitMask.asUInt & ((1.U << rrCnt) - 1.U)) << (exceptionQueueNum.U - rrCnt))
    val hasBankHit = bankHitMask.asUInt.orR
    val rrBankHitIndex = (PriorityEncoder(rrBankHitMask) +& rrCnt)(log2Ceil(exceptionQueueNum) - 1, 0)

    io.exceptionUpdateInfos(b) := Mux(hasBankHit, deqs(rrBankHitIndex), 0.U.asTypeOf(new ROBExceptionUpdateInfo))

    canExceptionDeqs(rrBankHitIndex) := hasBankHit

    rrCnt := Mux(hasBankHit, rrCnt + 1.U, 0.U)    
  }  

  for(i <- 0 until rdyQueueNum) {
    rdyWaitQueues(i).io.canDeq := canRdyDeqs(i)
  }

  for(i <- 0 until flushPCQueueNum) {
    flushPCWaitQueues(i).io.canDeq := canFlushPCDeqs(i)
  }

  for(i <- 0 until hasPredErrQueueNum) {
    hasPredErrWaitQueues(i).io.canDeq := canHasPredErrDeqs(i)
  }

  for(i <- 0 until resultQueueNum) {
    resultWaitQueues(i).io.canDeq := canResultDeqs(i)
  }

  for(i <- 0 until exceptionQueueNum) {
    exceptionWaitQueues(i).io.canDeq := canExceptionDeqs(i)
  }

  // stalls output
  for(i <- 0 until p(ALU_NUM)) {
    val idx1 = i
    val idx2 = i
    io.alu_stalls(i) := Cat(
      !rdyWaitQueues(idx1).io.canEnq,
      !flushPCWaitQueues(idx1).io.canEnq, 
      !hasPredErrWaitQueues(idx2).io.canEnq, 
      !resultWaitQueues(idx1).io.canEnq, 
      !exceptionWaitQueues(idx1).io.canEnq
    ).orR
  }

  for(i <- 0 until p(LDU_NUM)) {
    val idx1 = i + p(ALU_NUM)
    io.ldu_stalls(i) := Cat(
      !rdyWaitQueues(idx1).io.canEnq,
      !flushPCWaitQueues(idx1).io.canEnq, 
      !resultWaitQueues(idx1).io.canEnq, 
      !exceptionWaitQueues(idx1).io.canEnq
    ).orR    
  }

  for(i <- 0 until p(SYS_ALU_NUM)) {
    val idx1 = i + p(ALU_NUM) + p(LDU_NUM)
    val idx2 = i + p(ALU_NUM)
    io.sys_stalls(i) := Cat(
      !rdyWaitQueues(idx1).io.canEnq,
      !flushPCWaitQueues(idx1).io.canEnq, 
      !hasPredErrWaitQueues(idx2).io.canEnq, 
      !resultWaitQueues(idx1).io.canEnq, 
      !exceptionWaitQueues(idx1).io.canEnq
    ).orR    
  }

  for(i <- 0 until p(MULT_NUM)) {
    val idx1 = i + p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM)
    io.mult_stalls(i) := Cat(
      !rdyWaitQueues(idx1).io.canEnq,
      !flushPCWaitQueues(idx1).io.canEnq, 
      !resultWaitQueues(idx1).io.canEnq, 
      !exceptionWaitQueues(idx1).io.canEnq
    ).orR     
  }

  for(i <- 0 until p(DIV_NUM)) {
    val idx1 = i + p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + p(MULT_NUM)
    io.div_stalls(i) := Cat(
      !rdyWaitQueues(idx1).io.canEnq,
      !flushPCWaitQueues(idx1).io.canEnq, 
      !resultWaitQueues(idx1).io.canEnq, 
      !exceptionWaitQueues(idx1).io.canEnq
    ).orR     
  }

  for(i <- 0 until p(DIV_NUM)) {
    val idx1 = i + p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + 
      p(MULT_NUM) + p(DIV_NUM)
    io.rem_stalls(i) := Cat(
      !rdyWaitQueues(idx1).io.canEnq,
      !flushPCWaitQueues(idx1).io.canEnq, 
      !resultWaitQueues(idx1).io.canEnq, 
      !exceptionWaitQueues(idx1).io.canEnq
    ).orR     
  }
}