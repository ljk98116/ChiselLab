package MyCPU.middleend

import chisel3._
import chisel3.util._

import MyCPU.config._
import MyCPU.io._
import org.chipsalliance.cde.config._
import MyCPU.utils._

// use RR to choose banks to wb
class FTQWbQueue(implicit p: Parameters) extends Module {
	val bankNum = p(FETCH_WIDTH)
	val bankBits = log2Ceil(bankNum)
	val queueSize = 4
	val ptrWidth = log2Ceil(queueSize)

	val io = IO(new Bundle {
		val flush = Input(Bool())
		val aluResult = Input(Vec(p(ALU_NUM), new ALUResult))
		val ftq_ex_stalls = Output(Vec(p(ALU_NUM), Bool()))
		val wb_ftq_update = Output(Vec(p(FETCH_WIDTH), new FTQUpdateInfo))
	})

	val waitQueues = Seq.tabulate(p(ALU_NUM))(
		b => Module(new LUTRAMImpl(queueSize, new FTQUpdateInfo, "FTQWbQueueBank" + b.toString))
	)

	val ftq_update_enqs = WireInit(VecInit(
		Seq.fill(p(ALU_NUM))(0.U.asTypeOf(new FTQUpdateInfo))
	))

	for(b <- 0 until p(ALU_NUM)) {
		if(b < p(ALU_NUM)) {
			val item = WireInit(0.U.asTypeOf(new FTQUpdateInfo))
			item.valid := io.aluResult(b).valid
			item.FTQId := io.aluResult(b).FTQId
			item.flush_pc := io.aluResult(b).flush_pc
			item.hasPredErr := io.aluResult(b).hasException && 
				io.aluResult(b).exceptionType === CAUSE_EXCEPTION_VAL.BranchPredErr
			ftq_update_enqs(b) := item
		}
	}

	val deqs = WireInit(VecInit(
		Seq.fill(p(ALU_NUM))(0.U.asTypeOf(new FTQUpdateInfo))
	))

	for(b <- 0 until p(ALU_NUM)) {
		val headPtr = RegInit(0.U(ptrWidth.W))
		val tailPtr = RegInit(0.U(ptrWidth.W))

		waitQueues(b).io.en := !(reset.asBool)
		waitQueues(b).io.raddr := headPtr
		waitQueues(b).io.wen := false.B
		waitQueues(b).io.waddr := 0.U
		waitQueues(b).io.wdata := 0.U
		waitQueues(b).io.mask := ~(0.U)((new FTQUpdateInfo).getWidth.W)
		
		deqs(b) := Mux(headPtr =/= tailPtr, 
			waitQueues(b).io.rdata.asTypeOf(new FTQUpdateInfo),
			0.U.asTypeOf(new FTQUpdateInfo)
		)

		io.ftq_ex_stalls(b) := (tailPtr + 1.U) === headPtr

		when(!io.ftq_ex_stalls(b) && ftq_update_enqs(b).valid) {
			waitQueues(b).io.wen := true.B
			waitQueues(b).io.waddr := tailPtr
			waitQueues(b).io.wdata := ftq_update_enqs(b).asUInt
		}

		headPtr := Mux(io.flush, 0.U, headPtr + (!io.ftq_ex_stalls(b) && deqs(b).valid))
		tailPtr := Mux(io.flush, 0.U, tailPtr + (!io.ftq_ex_stalls(b) && ftq_update_enqs(b).valid).asUInt)
	}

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

//   for(b <- 0 until bankNum) {
//     val rrCnt = RegInit(0.U(log2Ceil(p(ALU_NUM)).W))
//     val deqFTQIds = deqs.map(_.FTQId)
//     val deqValids = deqs.map(_.valid)

//     val bankHitMask = VecInit((0 until p(ALU_NUM)).map(
//       i => deqFTQIds(i) === b.U && deqValids(i)
//     ))

//     val rrBankHitMask = (bankHitMask.asUInt >> rrCnt) | 
//       ((bankHitMask.asUInt & ((1.U << rrCnt) - 1.U)) << ((p(ALU_NUM)).U - rrCnt))
//     val hasBankHit = bankHitMask.asUInt.orR
//     val rrBankHitIndex = (PriorityEncoder(rrBankHitMask) +& rrCnt)(log2Ceil(p(ALU_NUM)) - 1, 0)

//     io.wb_ftq_update(b) := Mux(hasBankHit, deqs(rrBankHitIndex), 0.U.asTypeOf(new FTQUpdateInfo))

//     rrCnt := Mux(hasBankHit, rrCnt + 1.U, 0.U)    
//   }

    for (b <- 0 until p(FETCH_WIDTH)) {
        val ptrWidth = math.max(log2Ceil(bankNum), 1)
        val deqBankIds = deqs.map(_.FTQId(bankBits - 1, 0))
        val deqValids  = deqs.map(_.valid)

        val bankHitMask = WireInit(0.U(p(ALU_NUM).W))
        bankHitMask := Cat((0 until p(ALU_NUM)).map(i =>
            deqBankIds(i) === b.U && deqValids(i)
        ).reverse)

        dontTouch(bankHitMask)

        val start = RegInit(0.U(ptrWidth.W))
        val (access, hasAccess) = rrSelect(bankHitMask, start, p(ALU_NUM), ptrWidth)

        io.wb_ftq_update(b) := Mux(hasAccess,
            deqs(access),
            0.U.asTypeOf(new FTQUpdateInfo)
		)

        // === 下次起点 = access+1，回绕为 0 ===
        start := Mux(hasAccess,
            Mux(access === (p(ALU_NUM) - 1).U, 0.U, access + 1.U),
            0.U)
    }
}