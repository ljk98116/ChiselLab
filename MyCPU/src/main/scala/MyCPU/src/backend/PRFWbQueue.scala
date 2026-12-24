package MyCPU.backend

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

// per unit wb wait queue
// can impl as lutram to reduce area
class UnitPRFWbQueue[T <: Data](size: Int, gen: T, name: String)(implicit p: Parameters) extends Module {
    val ptrWidth = log2Ceil(size)
    val totalWritePorts = p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + p(MULT_NUM) +
        p(DIV_NUM) * 2

    assert(gen.typeName == (new ALUResult).typeName ||
        gen.typeName == (new LDUResult).typeName ||
        gen.typeName == (new SysResult).typeName
    )

    val io = IO(new Bundle {
        val flush = Input(Bool())
        val enq = Input(gen)
        val canEnq = Output(Bool())
        val deq = Output(new PRFWriteReq)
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
        if(x.typeName == (new ALUResult).typeName) return x.asTypeOf(new ALUResult).HasRd
        else if(x.typeName == (new LDUResult).typeName) return x.asTypeOf(new LDUResult).HasRd
        else if(x.typeName == (new SysResult).typeName) return x.asTypeOf(new SysResult).HasRd
        return false.B
    }

    def pd(x: T): UInt = {
        if(x.typeName == (new ALUResult).typeName) return x.asTypeOf(new ALUResult).pd
        else if(x.typeName == (new LDUResult).typeName) return x.asTypeOf(new LDUResult).pd
        else if(x.typeName == (new SysResult).typeName) return x.asTypeOf(new SysResult).pd
        return 0.U(p(PREG_WIDTH).W)
    }

    def rd(x: T): UInt = {
        return 0.U(p(AREG_WIDTH).W)
    }

    def result(x: T): UInt = {
        if(x.typeName == (new ALUResult).typeName) return x.asTypeOf(new ALUResult).result
        else if(x.typeName == (new LDUResult).typeName) return x.asTypeOf(new LDUResult).result
        else if(x.typeName == (new SysResult).typeName) return x.asTypeOf(new SysResult).result
        return 0.U(p(DATA_WIDTH).W)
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

        val deq = WireInit(0.U.asTypeOf(new PRFWriteReq))
        val item = waitQueue.io.rdata.asTypeOf(gen)

        deq.valid := valid(item)
        deq.pd := pd(item)
        deq.HasRd := HasRd(item)
        deq.rd := rd(item)
        deq.result := result(item)

        val deqItem = WireInit(0.U.asTypeOf(gen))
        deqItem := Mux(headPtr =/= tailPtr, item, 0.U.asTypeOf(gen))

        io.deq.valid := valid(deqItem)
        io.deq.pd := pd(deqItem)
        io.deq.HasRd := HasRd(deqItem)
        io.deq.rd := rd(deqItem)
        io.deq.result := result(deqItem)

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

// used as wb stage
class PRFWbQueue(implicit p: Parameters) extends Module {
    val bankNum = p(PRF_BANKNUM)
    val bankBits = log2Ceil(bankNum)
    
    val totalWritePorts = p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + p(MULT_NUM) +
        p(DIV_NUM) * 2

    val io = IO(new Bundle {
        val flush = Input(Bool())
        val aluResult = Input(Vec(p(ALU_NUM), new ALUResult))
        val lduResult = Input(Vec(p(LDU_NUM), new LDUResult))
        val sysResult = Input(Vec(p(SYS_ALU_NUM), new SysResult))

        val multResult = Input(Vec(p(MULT_NUM), new ALUResult))
        val divResult = Input(Vec(p(DIV_NUM), new ALUResult))
        val remResult = Input(Vec(p(DIV_NUM), new ALUResult))

        // may stall ex/mem before wb,because prf can not wb now
        val alu_stalls = Output(Vec(p(ALU_NUM), Bool()))
        val ldu_stalls = Output(Vec(p(LDU_NUM), Bool()))
        val sys_stalls = Output(Vec(p(SYS_ALU_NUM), Bool()))
        val mult_stalls = Output(Vec(p(MULT_NUM), Bool()))
        val div_stalls = Output(Vec(p(DIV_NUM), Bool()))
        val rem_stalls = Output(Vec(p(DIV_NUM), Bool()))

        val deqs = Output(Vec(bankNum, new PRFWriteReq))
    })

    // use per unit wb wait queue
    val alu_wait_queues = Seq.tabulate(p(ALU_NUM))(
        q => Module(new UnitPRFWbQueue(4, new ALUResult, "alu_prf_wb_waitqueue_" + q.toString)
    ))
    val ldu_wait_queues = Seq.tabulate(p(LDU_NUM))(
        q => Module(new UnitPRFWbQueue(4, new LDUResult, "ldu_prf_wb_waitqueue_" + q.toString)
    ))
    val sys_wait_queues = Seq.tabulate(p(SYS_ALU_NUM))(
        q => Module(new UnitPRFWbQueue(4, new SysResult, "sys_prf_wb_waitqueue_" + q.toString)
    ))
    val mult_wait_queues = Seq.tabulate(p(MULT_NUM))(
        q => Module(new UnitPRFWbQueue(4, new ALUResult, "mult_prf_wb_waitqueue_" + q.toString)
    ))    
    val div_wait_queues = Seq.tabulate(p(DIV_NUM))(
        q => Module(new UnitPRFWbQueue(4, new ALUResult, "div_prf_wb_waitqueue_" + q.toString))
    )
    val rem_wait_queues = Seq.tabulate(p(DIV_NUM))(
        q => Module(new UnitPRFWbQueue(4, new ALUResult, "rem_prf_wb_waitqueue_" + q.toString))
    )

    val deqs = WireInit(VecInit((0 until totalWritePorts).map(u => {
        if(u < p(ALU_NUM)) {
            val idx = u
            alu_wait_queues(idx).io.deq
        }
        else if(u < p(ALU_NUM) + p(LDU_NUM)) {
            val idx = u - p(ALU_NUM)
            ldu_wait_queues(idx).io.deq            
        }
        else if(u < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM)) {
            val idx = u - p(ALU_NUM) - p(LDU_NUM)
            sys_wait_queues(idx).io.deq            
        }
        else if(u < p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + p(MULT_NUM)) {
            val idx = u - p(ALU_NUM) - p(LDU_NUM) - p(SYS_ALU_NUM)
            mult_wait_queues(idx).io.deq            
        }
        else if(u < (totalWritePorts - p(DIV_NUM))) {
            val idx = u - (totalWritePorts - p(DIV_NUM) * 2)
            div_wait_queues(idx).io.deq              
        }
        else {
            val idx = u - (totalWritePorts - p(DIV_NUM))
            rem_wait_queues(idx).io.deq
        }
    })))

    val canDeqs = WireInit(VecInit(
        Seq.fill(totalWritePorts)(false.B)
    ))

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

    for (b <- 0 until p(PRF_BANKNUM)) {
        val ptrWidth = math.max(log2Ceil(p(PRF_BANKNUM)), 1)
        val deqBankIds = deqs.map(_.pd(bankBits - 1, 0))
        val deqValids  = deqs.map(_.valid)

        val bankHitMask = WireInit(0.U(p(PRF_BANKNUM).W))
        bankHitMask := Cat((0 until p(PRF_BANKNUM)).map(i =>
            deqBankIds(i) === b.U && deqValids(i)
        ).reverse)
        dontTouch(bankHitMask)

        val start = RegInit(0.U(ptrWidth.W))
        val (access, hasAccess) = rrSelect(bankHitMask, start, p(PRF_BANKNUM), ptrWidth)

        io.deqs(b) := Mux(hasAccess,
            deqs(access),
            0.U.asTypeOf(new PRFWriteReq))

        // === 关键：只在有访问时置位，避免错误覆盖 ===
        when (hasAccess) {
            canDeqs(access) := true.B
        }

        // === 下次起点 = access+1，回绕为 0 ===
        start := Mux(hasAccess,
            Mux(access === (p(PRF_BANKNUM) - 1).U, 0.U, access + 1.U),
            0.U)
    }

    for(q <- 0 until p(ALU_NUM)) {
        alu_wait_queues(q).io.flush := io.flush
        alu_wait_queues(q).io.enq := io.aluResult(q)
        val idx = q
        alu_wait_queues(q).io.canDeq := canDeqs(idx)

        io.alu_stalls(q) := !alu_wait_queues(q).io.canEnq
    }

    for(q <- 0 until p(LDU_NUM)) {
        ldu_wait_queues(q).io.flush := io.flush
        ldu_wait_queues(q).io.enq := io.lduResult(q)

        val idx = q + p(ALU_NUM)
        ldu_wait_queues(q).io.canDeq := canDeqs(idx)

        io.ldu_stalls(q) := !ldu_wait_queues(q).io.canEnq
    }

    for(q <- 0 until p(SYS_ALU_NUM)) {
        sys_wait_queues(q).io.flush := io.flush
        sys_wait_queues(q).io.enq := io.sysResult(q)

        val idx = q + p(ALU_NUM) + p(LDU_NUM)
        sys_wait_queues(q).io.canDeq := canDeqs(idx)

        io.sys_stalls(q) := !sys_wait_queues(q).io.canEnq
    }

    for(q <- 0 until p(MULT_NUM)) {
        mult_wait_queues(q).io.flush := io.flush
        mult_wait_queues(q).io.enq := io.multResult(q)

        val idx = q + p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM)
        mult_wait_queues(q).io.canDeq := canDeqs(idx)

        io.mult_stalls(q) := !mult_wait_queues(q).io.canEnq
    }

    for(q <- 0 until p(DIV_NUM)) {
        div_wait_queues(q).io.flush := io.flush
        div_wait_queues(q).io.enq := io.divResult(q)

        val div_idx = q + p(ALU_NUM) + p(LDU_NUM) + p(SYS_ALU_NUM) + p(MULT_NUM)
        div_wait_queues(q).io.canDeq := canDeqs(div_idx)

        io.div_stalls(q) := !div_wait_queues(q).io.canEnq

        rem_wait_queues(q).io.flush := io.flush
        rem_wait_queues(q).io.enq := io.remResult(q)

        val rem_idx = q + p(ALU_NUM) + p(LDU_NUM) + 
            p(SYS_ALU_NUM) + p(MULT_NUM) + p(DIV_NUM)
        rem_wait_queues(q).io.canDeq := canDeqs(rem_idx)

        io.rem_stalls(q) := !rem_wait_queues(q).io.canEnq        
    }
    
}