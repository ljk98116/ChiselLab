package MyCPU.backend

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._
import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

class SYSIQFreeIdBuffer(implicit p: Parameters) extends Module {
    val totalSize = p(SYSIQ_SIZE)
    val ptrWidth = log2Ceil(totalSize)
    val perBankSize = totalSize / p(SYS_ALU_NUM)
    val perBankPtrWith = log2Ceil(perBankSize)
    val bankBits = log2Ceil(p(SYS_ALU_NUM))

    val io = IO(new Bundle {
        val flush = Input(Bool())
        val stalls = Input(Vec(p(SYS_ALU_NUM), Bool()))
        val allocReq = Input(Vec(p(FETCH_WIDTH), Bool()))
        val allocResp = Output(Vec(p(FETCH_WIDTH), UInt(ptrWidth.W)))
        // select stage
        val writeReq = Input(Vec(p(SYS_ALU_NUM), new ALUIQFreeIdBufferWriteReq))
        val deqReady = Output(Bool())
    })

    val headPtr = RegInit(0.U(ptrWidth.W))
    val tailPtr = RegInit((totalSize - 1).U(ptrWidth.W))

    val buffer = RegInit(VecInit(
        Seq.tabulate(p(SYS_ALU_NUM))(
            b => VecInit(Seq.tabulate(perBankSize)(
                i => (b * perBankSize + i).U(ptrWidth.W)
            ))
        )
    ))

    val readCount = PopCount(io.allocReq)

    val recycle_writeReq = VecInit((0 until p(SYS_ALU_NUM)).map(
      i => PipeReg(io.writeReq(i), io.stalls(i), io.flush)
    ))
    
    val writeCount = PopCount(recycle_writeReq.map(_.valid))

    val used = tailPtr - headPtr
    val free = totalSize.U - used

    io.deqReady := free + readCount <= totalSize.U

    // read
    val readData = WireInit(VecInit(
        Seq.fill(p(FETCH_WIDTH))(0.U(ptrWidth.W))
    ))

    for(i <- 0 until p(FETCH_WIDTH)) {
        val rd_idx = headPtr + i.U
        val rd_bank = rd_idx(bankBits - 1, 0)
        val rd_row = rd_idx(ptrWidth - 1, bankBits)

        for(b <- 0 until p(SYS_ALU_NUM)) {
            when(b.U === rd_bank && io.allocReq(i) && io.deqReady) {
                readData(i) := buffer(b)(rd_row)
            }
        }

        io.allocResp(i) := readData(i)
    }

    // write
    // calculate prefix sum
    val writePrefixSum = WireInit(VecInit(
        Seq.fill(p(SYS_ALU_NUM))(0.U(bankBits.W))
    ))

    writePrefixSum(0) := 0.U
    for(i <- 1 until p(SYS_ALU_NUM)) {
        writePrefixSum(i) := writePrefixSum(i-1) + recycle_writeReq(i-1).valid
    }

    for(i <- 0 until p(SYS_ALU_NUM)) {
        val writeIdx = tailPtr + writePrefixSum(i)
        val writeBank = writeIdx(bankBits - 1, 0)
        val writeRow = writeIdx(ptrWidth - 1, bankBits)

        for(b <- 0 until p(SYS_ALU_NUM)) {
            when((b.U === writeBank) && io.writeReq(i).valid) {
                buffer(b)(writeRow) := io.writeReq(i).id
            }
        }
    }

    headPtr := Mux(io.flush, 0.U, headPtr + readCount)
    tailPtr := Mux(io.flush, (totalSize - 1).U, tailPtr + writeCount)
}

// OoO issue
class SYS_IQ(implicit p: Parameters) extends Module {
	val totalSize   = p(SYSIQ_SIZE)
	val perBankSize = totalSize / p(SYS_ALU_NUM)
	val ptrWidth    = log2Ceil(totalSize)
	val bankBits    = log2Ceil(p(SYS_ALU_NUM))

	val freeIdBuffer = Module(new SYSIQFreeIdBuffer)
	val wakeUpPortNum = WakeUpQueuePortNum(p)  

	val io = IO(new Bundle {
        val flush = Input(Bool())
        val stalls = Input(Vec(p(SYS_ALU_NUM), Bool()))
        val sys_uops = Input(Vec(p(FETCH_WIDTH), new uOp))
        val issue0_stall = Output(Bool())
        val wakeup_signals = Input(Vec(wakeUpPortNum, new WakeUpQueueEntry))
        val busyTableVec = Input(UInt((1 << p(PREG_WIDTH)).W))
		// check if csr is updated by prev insts
		val csr_readable_check_reqs = Output(Vec(p(SYS_ALU_NUM), new CSRRDAbleCheckReq))
		val csr_readable_check_resps = Input(Vec(p(SYS_ALU_NUM), new CSRRDAbleCheckResp))
        val sysiq_o = Output(Vec(p(SYS_ALU_NUM), new SYSIQEntry))		
	})

    // -------------------------
    // Enqueue prepare stage
    // -------------------------
    val sys_uops = WireInit(VecInit(
        Seq.fill(p(FETCH_WIDTH))(0.U.asTypeOf(new uOp))
    ))

    when(!io.flush) {
        sys_uops := io.sys_uops
    }

    val allocReqs  = VecInit(sys_uops.map(_.valid))
    val allocResps = freeIdBuffer.io.allocResp
    
    freeIdBuffer.io.allocReq := allocReqs
    freeIdBuffer.io.flush    := io.flush
    freeIdBuffer.io.stalls   := io.stalls

    // freeIdBuffer 本轮能否满足所有 allocReq
    val canEnq = freeIdBuffer.io.deqReady && !io.flush

    // Skid buffers for each bank
    class BufferItem extends Bundle with HasValid {
        val uOp   = new uOp
        val loc   = UInt(ptrWidth.W)
        val valid = Bool()
    }

    val skidBuffers = Seq.fill(p(SYS_ALU_NUM))(
        Module(new MultiPortQueueNW1R(p(FETCH_WIDTH) * 2, p(FETCH_WIDTH), "SYSIQSkidBuffer", new BufferItem))
    )

    // -------------------------
    // Entry RAM and age matrix
    // -------------------------
    val entryRam = RegInit(VecInit(Seq.fill(p(SYS_ALU_NUM))(
        VecInit(Seq.fill(perBankSize)(0.U.asTypeOf(new ALUIQEntry)))
    )))

    val ageMats = RegInit(VecInit(Seq.fill(p(SYS_ALU_NUM))(
        VecInit(Seq.fill(perBankSize)(0.U(perBankSize.W)))
    )))

    // -------------------------
    // Enqueue logic
    // -------------------------
    val enqUops = RegInit(VecInit(
        Seq.fill(p(SYS_ALU_NUM))(0.U.asTypeOf(new uOp))
    ))

    val enqLocs = RegInit(VecInit(
        Seq.fill(p(SYS_ALU_NUM))(0.U(ptrWidth.W))
    ))

    for (b <- 0 until p(SYS_ALU_NUM)) {
        val bankHits = VecInit((0 until p(FETCH_WIDTH)).map { i =>
            (allocResps(i)(bankBits - 1, 0) === b.U) && sys_uops(i).valid
        })
        val bankHitIndex = PriorityEncoder(bankHits)
        val hasBankHit   = bankHits.asUInt.orR

        val useCurrent = Wire(Bool())
        useCurrent := hasBankHit && !skidBuffers(b).io.deqReady

        // FIX Bug3: skidBuffer enq 条件用 useCurrent 区分
        //   useCurrent=true  → 只有 i > bankHitIndex 才进 skid
        //   useCurrent=false → 所有命中 uop 都进 skid (因为 bankHitIndex 不再走 current)
        val skidShouldEnq = WireInit(VecInit(
            Seq.fill(p(FETCH_WIDTH))(false.B)
        ))
        for (i <- 0 until p(FETCH_WIDTH)) {
            skidShouldEnq(i) := sys_uops(i).valid && bankHits(i) && hasBankHit &&
                                Mux(useCurrent, i.U > bankHitIndex, true.B)
        }

        // FIX Bug4: prefixSums 用同样的 skidShouldEnq 计算
        val prefixSums = WireInit(VecInit(
            Seq.fill(p(FETCH_WIDTH))(0.U(log2Ceil(p(FETCH_WIDTH)).W))
        ))
        prefixSums(0) := 0.U
        for (i <- 1 until p(FETCH_WIDTH)) {
            prefixSums(i) := prefixSums(i - 1) + skidShouldEnq(i - 1).asUInt
        }

        for (i <- 0 until p(FETCH_WIDTH)) {
            skidBuffers(b).io.enqValid(i) := false.B
            skidBuffers(b).io.enq(i) := 0.U.asTypeOf(new BufferItem)
        }

        for (i <- 0 until p(FETCH_WIDTH)) {
            val bufferItem = WireInit(0.U.asTypeOf(new BufferItem))
            bufferItem.uOp   := sys_uops(i)
            bufferItem.loc   := allocResps(i)
            bufferItem.valid := skidShouldEnq(i)
            skidBuffers(b).io.enq(prefixSums(i))      := bufferItem
            skidBuffers(b).io.enqValid(prefixSums(i)) := bufferItem.valid
        }

        skidBuffers(b).io.deqValid := true.B
        skidBuffers(b).io.flush    := io.flush

        enqUops(b) := Mux(useCurrent, sys_uops(bankHitIndex),
                            Mux(skidBuffers(b).io.deqReady, skidBuffers(b).io.deq.uOp,
                                0.U.asTypeOf(new uOp)))
        enqLocs(b) := Mux(useCurrent, allocResps(bankHitIndex),
                            Mux(skidBuffers(b).io.deqReady, skidBuffers(b).io.deq.loc, 0.U))
    }

    io.issue0_stall := !canEnq ||  
        skidBuffers.map(m => !m.io.enqReady).reduce(_||_)  

    
}