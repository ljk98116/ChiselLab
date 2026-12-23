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
    val bankBits = log2Ceil(bankNum)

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
			else if(gen.typeName == (new SysResult).typeName) return x.asTypeOf(new SysResult).valid
			return false.B
    }

    def HasRd(x: T): Bool = {
			if(gen.typeName == (new ALUResult).typeName) return x.asTypeOf(new ALUResult).HasRd
			else if(gen.typeName == (new LDUResult).typeName) return x.asTypeOf(new LDUResult).HasRd
			else if(gen.typeName == (new SysResult).typeName) return x.asTypeOf(new SysResult).HasRd
			return false.B
    }

    def hasException(x: T): Bool = {
			if(gen.typeName == (new ALUResult).typeName) return x.asTypeOf(new ALUResult).hasException
			return false.B
    }

    def flush_pc(x: T): UInt = {
			if(x.typeName == (new ALUResult).typeName) return x.asTypeOf(new ALUResult).flush_pc
			else if(x.typeName == (new LDUResult).typeName) return x.asTypeOf(new LDUResult).flush_pc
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

    def exceptionType(x: T): UInt = {
			if(x.typeName == (new ALUResult).typeName) return x.asTypeOf(new ALUResult).exceptionType
			// to do , add others
			return CAUSE_EXCEPTION_VAL.Normal(p(EXCEPTION_WIDTH) - 1, 0)
    }

    def csr_write_en(x: T): Bool = {
			if(x.typeName == (new SysResult).typeName) return x.asTypeOf(new SysResult).csr_write_en
			return false.B
    }

    def csr_id(x: T): UInt = {
			if(x.typeName == (new SysResult).typeName) return x.asTypeOf(new SysResult).csr_id
			return 0.U
    }

    def csr_write_data(x: T): UInt = {
			if(x.typeName == (new SysResult).typeName) return x.asTypeOf(new SysResult).csr_write_data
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

        val deq = WireDefault(0.U.asTypeOf(gen1))
        val item = waitQueue.io.rdata.asTypeOf(gen)

        if(gen1.typeName == (new ROBTargetUpdateInfo).typeName) {
					val deqInfo = Wire(new ROBTargetUpdateInfo)
					deqInfo.valid    := valid(item)
					deqInfo.robLoc   := robLoc(item)
					deqInfo.flush_pc := flush_pc(item)
					deq := deqInfo.asTypeOf(gen1)
        } else if(gen1.typeName == (new ROBRdyUpdateInfo).typeName) {
					val deqInfo = Wire(new ROBRdyUpdateInfo)
					deqInfo.valid  := valid(item)
					deqInfo.robLoc := robLoc(item)
					deqInfo.rdy    := valid(item)
					deq := deqInfo.asTypeOf(gen1)
        } else if(gen1.typeName == (new ROBExceptionUpdateInfo).typeName) {
					val deqInfo = Wire(new ROBExceptionUpdateInfo)
					deqInfo.valid  := valid(item)
					deqInfo.robLoc := robLoc(item)
					deqInfo.exceptionType := exceptionType(item)
					// to do: 如有异常字段在此填入
					deq := deqInfo.asTypeOf(gen1)
        } else if(gen1.typeName == (new ROBResultUpdateInfo).typeName) {
					val deqInfo = Wire(new ROBResultUpdateInfo)
					deqInfo.valid  := valid(item)
					deqInfo.robLoc := robLoc(item)
					deqInfo.result := result(item)
					deq := deqInfo.asTypeOf(gen1)
        } else if(gen1.typeName == (new ROBHasExceptionUpdateInfo).typeName) {
					val deqInfo = Wire(new ROBHasExceptionUpdateInfo)
					deqInfo.valid      := valid(item)
					deqInfo.robLoc     := robLoc(item)
					deqInfo.hasException := hasException(item)
					deq := deqInfo.asTypeOf(gen1)
        } else if(gen1.typeName == (new ROBCSRWriteReq).typeName) {
					val deqInfo = Wire(new ROBCSRWriteReq)
					deqInfo.valid      := valid(item)
					deqInfo.csr_id     := csr_id(item)
					deqInfo.csr_write_data := csr_write_data(item)
					deqInfo.robLoc := robLoc(item)
					deqInfo.write_en := csr_write_en(item)
					deq := deqInfo.asTypeOf(gen1)
				}

        val deqItem = WireInit(0.U.asTypeOf(gen1))
        deqItem := Mux(headPtr =/= tailPtr, deq, 0.U.asTypeOf(gen1))

        io.deq := deqItem

        // canEnq：若该指令本身不需要入队，则不受队列容量限制
        io.canEnq := ((tailPtr + 1.U) =/= headPtr)

        val doEnq = io.canEnq && valid(io.enq)

        when(doEnq) {
					waitQueue.io.wen := true.B
					waitQueue.io.waddr := tailPtr
					waitQueue.io.wdata := io.enq.asUInt
					waitQueue.io.mask := ~(0.U)(gen.getWidth.W)
        }

        headPtr := Mux(io.flush, 0.U, headPtr + (io.canDeq && headPtr =/= tailPtr))
        tailPtr := Mux(io.flush, 0.U, tailPtr + doEnq)
    }
}

// use skid buffer to implement ROB write back queue
// size is per unit queue size
class ROBWbQueue(size: Int)(implicit p: Parameters) extends Module {
	val bankBits = log2Ceil(p(FETCH_WIDTH))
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
		val hasExceptionUpdateInfos = Output(Vec(p(FETCH_WIDTH), new ROBHasExceptionUpdateInfo))
		val resultUpdateInfos = Output(Vec(p(FETCH_WIDTH), new ROBResultUpdateInfo))
		val exceptionUpdateInfos = Output(Vec(p(FETCH_WIDTH), new ROBExceptionUpdateInfo))
		val csrWriteReqs = Output(Vec(p(FETCH_WIDTH), new ROBCSRWriteReq))
	})

	val rdyQueueNum = p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + p(MULT_NUM) + p(DIV_NUM) * 2
	val flushPCQueueNum = rdyQueueNum
	val hasExceptionQueueNum = rdyQueueNum
	val resultQueueNum = rdyQueueNum
	val exceptionQueueNum = rdyQueueNum
	val csrWriteReqQueueNum = rdyQueueNum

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

	val hasExceptionWaitQueues = Seq.tabulate(hasExceptionQueueNum)(
		q => {
			if(q < p(ALU_NUM)) {
				Module(new UnitROBWbQueue(4, new ALUResult, new ROBHasExceptionUpdateInfo))
			}
			else if(q < p(ALU_NUM) + p(LDU_NUM)) {
				Module(new UnitROBWbQueue(4, new LDUResult, new ROBHasExceptionUpdateInfo))
			}
			else if(q < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM)) {
				Module(new UnitROBWbQueue(4, new SysResult, new ROBHasExceptionUpdateInfo))
			}
			else {
				Module(new UnitROBWbQueue(4, new ALUResult, new ROBHasExceptionUpdateInfo))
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

	val csrWriteReqWaitQueues = Seq.tabulate(exceptionQueueNum)(
		q => {
			if(q < p(ALU_NUM)) {
				Module(new UnitROBWbQueue(4, new ALUResult, new ROBCSRWriteReq))
			}
			else if(q < p(ALU_NUM) + p(LDU_NUM)) {
				Module(new UnitROBWbQueue(4, new LDUResult, new ROBCSRWriteReq))
			}
			else if(q < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM)) {
				Module(new UnitROBWbQueue(4, new SysResult, new ROBCSRWriteReq))
			}
			else {
				Module(new UnitROBWbQueue(4, new ALUResult, new ROBCSRWriteReq))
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

	for(i <- 0 until hasExceptionQueueNum) {
		hasExceptionWaitQueues(i).io.flush := io.flush
		if(i < p(ALU_NUM)) {
			hasExceptionWaitQueues(i).io.enq := io.aluResult(i)
		}
		else if(i < p(ALU_NUM) + p(LDU_NUM)) {
			val idx = i - p(ALU_NUM)
			hasExceptionWaitQueues(i).io.enq := io.lduResult(idx)
		}
		else if(i < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM)) {
			val idx = i - p(ALU_NUM) - p(LDU_NUM)
			hasExceptionWaitQueues(i).io.enq := io.sysResult(idx)
		}
		else if(i < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + p(MULT_NUM)) {
			val idx = i - p(ALU_NUM) - p(LDU_NUM) - p(SYS_ALU_NUM)
			hasExceptionWaitQueues(i).io.enq := io.multResult(idx)      
		}
		else if(i < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + p(MULT_NUM) + p(DIV_NUM)) {
			val idx = i - p(ALU_NUM) - p(LDU_NUM) - p(MULT_NUM) - p(SYS_ALU_NUM)
			hasExceptionWaitQueues(i).io.enq := io.divResult(idx)      
		}
		else {
			val idx = i - p(ALU_NUM) - p(LDU_NUM) - p(SYS_ALU_NUM) - p(MULT_NUM) - p(DIV_NUM)
			hasExceptionWaitQueues(i).io.enq := io.remResult(idx)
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

	for(i <- 0 until csrWriteReqQueueNum) {
		csrWriteReqWaitQueues(i).io.flush := io.flush
		if(i < p(ALU_NUM)) {
			csrWriteReqWaitQueues(i).io.enq := io.aluResult(i)
		}
		else if(i < p(ALU_NUM) + p(LDU_NUM)) {
			val idx = i - p(ALU_NUM)
			csrWriteReqWaitQueues(i).io.enq := io.lduResult(idx)
		}
		else if(i < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM)) {
			val idx = i - p(ALU_NUM) - p(LDU_NUM)
			csrWriteReqWaitQueues(i).io.enq := io.sysResult(idx)
		}
		else if(i < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + p(MULT_NUM)) {
			val idx = i - p(ALU_NUM) - p(LDU_NUM) - p(SYS_ALU_NUM)
			csrWriteReqWaitQueues(i).io.enq := io.multResult(idx)      
		}
		else if(i < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + p(MULT_NUM) + p(DIV_NUM)) {
			val idx = i - p(ALU_NUM) - p(LDU_NUM) - p(MULT_NUM) - p(SYS_ALU_NUM)
			csrWriteReqWaitQueues(i).io.enq := io.divResult(idx)      
		}
		else {
			val idx = i - p(ALU_NUM) - p(LDU_NUM) - p(SYS_ALU_NUM) - p(MULT_NUM) - p(DIV_NUM)
			csrWriteReqWaitQueues(i).io.enq := io.remResult(idx)
		}
	}

	// rr select 
	val canRdyDeqs = WireInit(VecInit(
		Seq.fill(rdyQueueNum)(false.B)
	))
	val canFlushPCDeqs = WireInit(VecInit(
		Seq.fill(flushPCQueueNum)(false.B)
	))
	val canhasExceptionDeqs = WireInit(VecInit(
		Seq.fill(hasExceptionQueueNum)(false.B)
	))
	val canResultDeqs = WireInit(VecInit(
		Seq.fill(resultQueueNum)(false.B)
	))
	val canExceptionDeqs = WireInit(VecInit(
		Seq.fill(exceptionQueueNum)(false.B)
	))
	val canCSRWriteReqDeqs = WireInit(VecInit(
		Seq.fill(csrWriteReqQueueNum)(false.B)
	))
  
	val rdyDeqs = VecInit(rdyWaitQueues.map(_.io.deq))
	val flushPCDeqs = VecInit(flushPCWaitQueues.map(_.io.deq))
	val hasExceptionDeqs = VecInit(hasExceptionWaitQueues.map(_.io.deq))
	val resultDeqs = VecInit(resultWaitQueues.map(_.io.deq))
	val exceptionDeqs = VecInit(exceptionWaitQueues.map(_.io.deq))
	val csrWriteReqDeqs = VecInit(csrWriteReqWaitQueues.map(_.io.deq))

	// RR 选择：从 rrCnt 开始循环查找，找不到再回绕到低位
	// ========= RR 选择器（组合逻辑） =========
	// 输入：
	//   hitMask : N bit 命中向量，第 i 位表示第 i 个队列是否命中当前 bank
	//   start   : 下次搜索起点，范围 [0, N-1]；从 start 到 N-1，然后回绕到 0 到 start-1
	// 输出：
	//   access    : 选中的索引
	//   hasAccess : 是否命中
	def rrSelect(hitMask: UInt, start: UInt, n: Int, ptrWidth: Int): (UInt, Bool) = {
		val upperMask = hitMask >> start
		val lowerMask = hitMask & ((1.U(n.W) << start) - 1.U)
		val upperHit  = upperMask.orR
		val lowerHit  = lowerMask.orR
		val access = Mux(upperHit,
				(PriorityEncoder(upperMask) +& start)(ptrWidth - 1, 0),
				PriorityEncoder(lowerMask))
		val hasAccess = upperHit || lowerHit
		(access, hasAccess)
	}

    // ========= rdy RR =========
    for (b <- 0 until p(FETCH_WIDTH)) {
        val ptrWidth = math.max(log2Ceil(rdyQueueNum), 1)
        val deqBankIds = rdyDeqs.map(_.robLoc(bankBits - 1, 0))
        val deqValids  = rdyDeqs.map(_.valid)

        val bankHitMask = WireInit(0.U(rdyQueueNum.W))
        bankHitMask := Cat((0 until rdyQueueNum).map(i =>
            deqBankIds(i) === b.U && deqValids(i)
        ).reverse)
        dontTouch(bankHitMask)

        val start = RegInit(0.U(ptrWidth.W))
        val (access, hasAccess) = rrSelect(bankHitMask, start, rdyQueueNum, ptrWidth)

        io.rdyUpdateInfos(b) := Mux(hasAccess,
            rdyDeqs(access),
            0.U.asTypeOf(new ROBRdyUpdateInfo))

        // === 关键：只在有访问时置位，避免错误覆盖 ===
        when (hasAccess) {
            canRdyDeqs(access) := true.B
        }

        // === 下次起点 = access+1，回绕为 0 ===
        start := Mux(hasAccess,
            Mux(access === (rdyQueueNum - 1).U, 0.U, access + 1.U),
            0.U)
    }

    for (b <- 0 until p(FETCH_WIDTH)) {
        val ptrWidth = math.max(log2Ceil(flushPCQueueNum), 1)
        val deqBankIds = flushPCDeqs.map(_.robLoc(bankBits - 1, 0))
        val deqValids  = flushPCDeqs.map(_.valid)

        val bankHitMask = WireInit(0.U(flushPCQueueNum.W))
        bankHitMask := Cat((0 until flushPCQueueNum).map(i =>
            deqBankIds(i) === b.U && deqValids(i)
        ).reverse)
        dontTouch(bankHitMask)

        val start = RegInit(0.U(ptrWidth.W))
        val (access, hasAccess) = rrSelect(bankHitMask, start, flushPCQueueNum, ptrWidth)

        io.flushPCUpdateInfos(b) := Mux(hasAccess,
            flushPCDeqs(access),
            0.U.asTypeOf(new ROBTargetUpdateInfo))

        // === 关键：只在有访问时置位，避免错误覆盖 ===
        when (hasAccess) {
            canFlushPCDeqs(access) := true.B
        }

        // === 下次起点 = access+1，回绕为 0 ===
        start := Mux(hasAccess,
            Mux(access === (flushPCQueueNum - 1).U, 0.U, access + 1.U),
            0.U)
    }  

    for (b <- 0 until p(FETCH_WIDTH)) {
        val ptrWidth = math.max(log2Ceil(hasExceptionQueueNum), 1)
        val deqBankIds = hasExceptionDeqs.map(_.robLoc(bankBits - 1, 0))
        val deqValids  = hasExceptionDeqs.map(_.valid)

        val bankHitMask = WireInit(0.U(hasExceptionQueueNum.W))
        bankHitMask := Cat((0 until hasExceptionQueueNum).map(i =>
            deqBankIds(i) === b.U && deqValids(i)
        ).reverse)
        dontTouch(bankHitMask)

        val start = RegInit(0.U(ptrWidth.W))
        val (access, hasAccess) = rrSelect(bankHitMask, start, hasExceptionQueueNum, ptrWidth)

        io.hasExceptionUpdateInfos(b) := Mux(hasAccess,
            hasExceptionDeqs(access),
            0.U.asTypeOf(new ROBHasExceptionUpdateInfo))

        // === 关键：只在有访问时置位，避免错误覆盖 ===
        when (hasAccess) {
            canhasExceptionDeqs(access) := true.B
        }

        // === 下次起点 = access+1，回绕为 0 ===
        start := Mux(hasAccess,
            Mux(access === (hasExceptionQueueNum - 1).U, 0.U, access + 1.U),
            0.U)
    }

    for (b <- 0 until p(FETCH_WIDTH)) {
        val ptrWidth = math.max(log2Ceil(resultQueueNum), 1)
        val deqBankIds = resultDeqs.map(_.robLoc(bankBits - 1, 0))
        val deqValids  = resultDeqs.map(_.valid)

        val bankHitMask = WireInit(0.U(resultQueueNum.W))
        bankHitMask := Cat((0 until resultQueueNum).map(i =>
            deqBankIds(i) === b.U && deqValids(i)
        ).reverse)
        dontTouch(bankHitMask)

        val start = RegInit(0.U(ptrWidth.W))
        val (access, hasAccess) = rrSelect(bankHitMask, start, resultQueueNum, ptrWidth)

        io.resultUpdateInfos(b) := Mux(hasAccess,
            resultDeqs(access),
            0.U.asTypeOf(new ROBResultUpdateInfo))

        // === 关键：只在有访问时置位，避免错误覆盖 ===
        when (hasAccess) {
            canResultDeqs(access) := true.B
        }

        // === 下次起点 = access+1，回绕为 0 ===
        start := Mux(hasAccess,
            Mux(access === (resultQueueNum - 1).U, 0.U, access + 1.U),
            0.U)
    } 

    for (b <- 0 until p(FETCH_WIDTH)) {
        val ptrWidth = math.max(log2Ceil(exceptionQueueNum), 1)
        val deqBankIds = exceptionDeqs.map(_.robLoc(bankBits - 1, 0))
        val deqValids  = exceptionDeqs.map(_.valid)

        val bankHitMask = WireInit(0.U(exceptionQueueNum.W))
        bankHitMask := Cat((0 until exceptionQueueNum).map(i =>
            deqBankIds(i) === b.U && deqValids(i)
        ).reverse)
        dontTouch(bankHitMask)

        val start = RegInit(0.U(ptrWidth.W))
        val (access, hasAccess) = rrSelect(bankHitMask, start, exceptionQueueNum, ptrWidth)

        io.exceptionUpdateInfos(b) := Mux(hasAccess,
            exceptionDeqs(access),
            0.U.asTypeOf(new ROBExceptionUpdateInfo))

        // === 关键：只在有访问时置位，避免错误覆盖 ===
        when (hasAccess) {
            canExceptionDeqs(access) := true.B
        }

        // === 下次起点 = access+1，回绕为 0 ===
        start := Mux(hasAccess,
            Mux(access === (exceptionQueueNum - 1).U, 0.U, access + 1.U),
            0.U)
    } 

    for (b <- 0 until p(FETCH_WIDTH)) {
        val ptrWidth = math.max(log2Ceil(csrWriteReqQueueNum), 1)
        val deqBankIds = csrWriteReqDeqs.map(_.robLoc(bankBits - 1, 0))
        val deqValids  = csrWriteReqDeqs.map(_.valid)

        val bankHitMask = WireInit(0.U(csrWriteReqQueueNum.W))
        bankHitMask := Cat((0 until csrWriteReqQueueNum).map(i =>
            deqBankIds(i) === b.U && deqValids(i)
        ).reverse)
        dontTouch(bankHitMask)

        val start = RegInit(0.U(ptrWidth.W))
        val (access, hasAccess) = rrSelect(bankHitMask, start, csrWriteReqQueueNum, ptrWidth)

        io.csrWriteReqs(b) := Mux(hasAccess,
            csrWriteReqDeqs(access),
            0.U.asTypeOf(new ROBCSRWriteReq))

        // === 关键：只在有访问时置位，避免错误覆盖 ===
        when (hasAccess) {
            canCSRWriteReqDeqs(access) := true.B
        }

        // === 下次起点 = access+1，回绕为 0 ===
        start := Mux(hasAccess,
            Mux(access === (csrWriteReqQueueNum - 1).U, 0.U, access + 1.U),
            0.U)
    }

	for(i <- 0 until rdyQueueNum) {
		rdyWaitQueues(i).io.canDeq := canRdyDeqs(i)
	}

	for(i <- 0 until flushPCQueueNum) {
		flushPCWaitQueues(i).io.canDeq := canFlushPCDeqs(i)
	}

	for(i <- 0 until hasExceptionQueueNum) {
		hasExceptionWaitQueues(i).io.canDeq := canhasExceptionDeqs(i)
	}

	for(i <- 0 until resultQueueNum) {
		resultWaitQueues(i).io.canDeq := canResultDeqs(i)
	}

	for(i <- 0 until exceptionQueueNum) {
		exceptionWaitQueues(i).io.canDeq := canExceptionDeqs(i)
	}

	for(i <- 0 until csrWriteReqQueueNum) {
		csrWriteReqWaitQueues(i).io.canDeq := canCSRWriteReqDeqs(i)
	}

	// stalls output
	for(i <- 0 until p(ALU_NUM)) {
		val idx = i
		io.alu_stalls(i) := Cat(
			!rdyWaitQueues(idx).io.canEnq,
			!flushPCWaitQueues(idx).io.canEnq, 
			!hasExceptionWaitQueues(idx).io.canEnq, 
			!resultWaitQueues(idx).io.canEnq, 
			!exceptionWaitQueues(idx).io.canEnq,
			!csrWriteReqWaitQueues(idx).io.canEnq
		).orR
	}

	for(i <- 0 until p(LDU_NUM)) {
		val idx1 = i + p(ALU_NUM)
		io.ldu_stalls(i) := Cat(
			!rdyWaitQueues(idx1).io.canEnq,
			!flushPCWaitQueues(idx1).io.canEnq, 
			!resultWaitQueues(idx1).io.canEnq, 
			!exceptionWaitQueues(idx1).io.canEnq,
			!csrWriteReqWaitQueues(idx1).io.canEnq
		).orR    
	}

	for(i <- 0 until p(SYS_ALU_NUM)) {
		val idx1 = i + p(ALU_NUM) + p(LDU_NUM)
		io.sys_stalls(i) := Cat(
			!rdyWaitQueues(idx1).io.canEnq,
			!flushPCWaitQueues(idx1).io.canEnq, 
			!hasExceptionWaitQueues(idx1).io.canEnq, 
			!resultWaitQueues(idx1).io.canEnq, 
			!exceptionWaitQueues(idx1).io.canEnq,
			!csrWriteReqWaitQueues(idx1).io.canEnq
		).orR    
	}

	for(i <- 0 until p(MULT_NUM)) {
		val idx1 = i + p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM)
		io.mult_stalls(i) := Cat(
			!rdyWaitQueues(idx1).io.canEnq,
			!flushPCWaitQueues(idx1).io.canEnq, 
			!resultWaitQueues(idx1).io.canEnq, 
			!exceptionWaitQueues(idx1).io.canEnq,
			!csrWriteReqWaitQueues(idx1).io.canEnq
		).orR     
	}

	for(i <- 0 until p(DIV_NUM)) {
		val idx1 = i + p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + p(MULT_NUM)
		io.div_stalls(i) := Cat(
			!rdyWaitQueues(idx1).io.canEnq,
			!flushPCWaitQueues(idx1).io.canEnq, 
			!resultWaitQueues(idx1).io.canEnq, 
			!exceptionWaitQueues(idx1).io.canEnq,
			!csrWriteReqWaitQueues(idx1).io.canEnq
		).orR     
	}

	for(i <- 0 until p(DIV_NUM)) {
		val idx1 = i + p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + 
		p(MULT_NUM) + p(DIV_NUM)
		io.rem_stalls(i) := Cat(
			!rdyWaitQueues(idx1).io.canEnq,
			!flushPCWaitQueues(idx1).io.canEnq, 
			!resultWaitQueues(idx1).io.canEnq, 
			!exceptionWaitQueues(idx1).io.canEnq,
			!csrWriteReqWaitQueues(idx1).io.canEnq
		).orR     
	}
}