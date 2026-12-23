package MyCPU.backend

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._
import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

class SYSIQFreeIdBuffer(implicit p: Parameters) extends Module {
    val totalSize   = p(ALUIQ_SIZE)
    val ptrWidth    = log2Ceil(totalSize)
    val perBankSize = totalSize / p(SYS_ALU_NUM)
    val bankBits    = log2Ceil(p(SYS_ALU_NUM))

    val io = IO(new Bundle {
        val flush     = Input(Bool())
        val stalls    = Input(Vec(p(SYS_ALU_NUM), Bool()))
        val allocReq  = Input(Vec(p(FETCH_WIDTH), Bool()))
        val allocResp = Output(Vec(p(FETCH_WIDTH), UInt(ptrWidth.W)))
        // select stage
        val writeReq = Input(Vec(p(SYS_ALU_NUM), new ALUIQFreeIdBufferWriteReq))
        val deqReady = Output(Bool())
    })

    // ---------------- state ----------------
    // headPtr: next slot to read (allocate out)
    // tailPtr: last slot written; next write goes to tailPtr+1
    // 初始: head=0, tail=totalSize-1, buffer 全初始化 => 池子是满的 (所有 id 都 free)
    val headPtr   = RegInit(0.U(ptrWidth.W))
    val tailPtr   = RegInit((totalSize - 1).U(ptrWidth.W))
    // 用计数器跟踪 free id 数量, 避免用 head/tail 推断 (full 和 empty 的 mod 表示相同)
    val freeCount = RegInit(totalSize.U((ptrWidth + 1).W))

    val buffer = RegInit(VecInit(
        Seq.tabulate(p(SYS_ALU_NUM))(
            b => VecInit(Seq.tabulate(perBankSize)(
                i => (b + i * p(SYS_ALU_NUM)).U(ptrWidth.W)
            ))
        )
    ))

    // ---------------- write (release back) ----------------
    // writeReq 的 valid 来自 ALUIQ 的 issueEnable, 已经隐含 !stall 检查,
    // 因此直接使用 io.writeReq 即可 (不需要 PipeReg + stall mask)
    val writeValidVec = VecInit(io.writeReq.map(_.valid))
    val writeCount    = PopCount(writeValidVec)

    // write prefix sum: 每个 write port 写到 tailPtr+1, +2, ...
    val writePrefixWidth = log2Ceil(p(SYS_ALU_NUM) + 1)
    val writePrefixSum = WireInit(VecInit(
        Seq.fill(p(SYS_ALU_NUM))(0.U(writePrefixWidth.W))
    ))
    writePrefixSum(0) := 0.U
    for (i <- 1 until p(SYS_ALU_NUM)) {
        writePrefixSum(i) := writePrefixSum(i - 1) + writeValidVec(i - 1)
    }

    for (i <- 0 until p(SYS_ALU_NUM)) {
        val writeIdx  = tailPtr + 1.U + writePrefixSum(i)
        val writeBank = writeIdx(bankBits - 1, 0)
        val writeRow  = writeIdx(ptrWidth - 1, bankBits)

        when(writeValidVec(i)) {
            for (b <- 0 until p(SYS_ALU_NUM)) {
                when(b.U === writeBank) {
                    buffer(b)(writeRow) := io.writeReq(i).id
                }
            }
        }
    }

    // ---------------- read (allocate out) ----------------
    // 用 prefix sum 压缩 gap: 只有 allocReq=true 的 lane 才占用 headPtr 之后的连续位置
    val readPrefixWidth = log2Ceil(p(FETCH_WIDTH) + 1)
    val allocPrefixSum = WireInit(VecInit(
        Seq.fill(p(FETCH_WIDTH))(0.U(readPrefixWidth.W))
    ))
    allocPrefixSum(0) := 0.U
    for (i <- 1 until p(FETCH_WIDTH)) {
        allocPrefixSum(i) := allocPrefixSum(i - 1) + io.allocReq(i - 1)
    }
    val readCount = PopCount(io.allocReq)

    // deqReady: 池子里的 free id 数量是否够本轮所有 allocReq
    io.deqReady := freeCount >= readCount

    // 每 lane 是否可读
    val readAbleVec = WireInit(VecInit(
        Seq.fill(p(FETCH_WIDTH))(false.B)
    ))
    for (i <- 0 until p(FETCH_WIDTH)) {
        readAbleVec(i) := io.allocReq(i) && (allocPrefixSum(i) < freeCount)
    }

    // 每个 lane 从 headPtr + allocPrefixSum(i) 读取 (压缩分配, 不浪费位置)
    val readData = WireInit(VecInit(
        Seq.fill(p(FETCH_WIDTH))(0.U(ptrWidth.W))
    ))
    for (i <- 0 until p(FETCH_WIDTH)) {
        val rd_idx  = headPtr + allocPrefixSum(i)
        val rd_bank = rd_idx(bankBits - 1, 0)
        val rd_row  = rd_idx(ptrWidth - 1, bankBits)

        readData(i) := Mux(
            readAbleVec(i),
            Mux1H(Seq.tabulate(p(SYS_ALU_NUM))(
                b => (b.U === rd_bank) -> buffer(b)(rd_row)
            )),
            0.U
        )
        io.allocResp(i) := readData(i)
    }

    // ---------------- state update ----------------
    when(io.flush) {
        for (b <- 0 until p(SYS_ALU_NUM)) {
            for (i <- 0 until perBankSize) {
                buffer(b)(i.U) := (b + i * p(SYS_ALU_NUM)).U(ptrWidth.W)
            }
        }
        headPtr   := 0.U
        tailPtr   := (totalSize - 1).U
        freeCount := totalSize.U
    }.otherwise {
        headPtr   := headPtr + readCount
        tailPtr   := tailPtr + writeCount
        freeCount := freeCount - readCount + writeCount
    }
}

// OoO issue
// CSRRS/C/W all needs to write csr, 
// so after issue rob's readable vec must be updated in 1 cycle
class SYSIQ(implicit p: Parameters) extends Module {
	val totalSize   = p(SYSIQ_SIZE)
	val perBankSize = totalSize / p(SYS_ALU_NUM)
	val ptrWidth    = log2Ceil(totalSize)
	val bankBits    = log2Ceil(p(SYS_ALU_NUM))

	val freeIdBuffer = Module(new SYSIQFreeIdBuffer)
	val wakeUpPortNum = WakeUpQueuePortNum(p)  

	val io = IO(new Bundle {
        val flush = Input(Bool())
        val stalls = Input(Vec(p(SYS_ALU_NUM), Bool()))
        val rob_state = Input(Bool())
        val sys_uops = Input(Vec(p(FETCH_WIDTH), new uOp))
        val issue0_stall = Output(Bool())
        val wakeup_signals = Input(Vec(wakeUpPortNum, new WakeUpQueueEntry))
        val busytableVec = Input(UInt((1 << p(PREG_WIDTH)).W))
		// check if csr is updated by prev insts
		val csr_readable_check_reqs = Output(Vec(totalSize, new CSRRDAbleCheckReq))
		val csr_readable_check_resps = Input(Vec(totalSize, new CSRRDAbleCheckResp))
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
    val canEnq = freeIdBuffer.io.deqReady && !io.flush && !io.rob_state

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
        VecInit(Seq.fill(perBankSize)(0.U.asTypeOf(new SYSIQEntry)))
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

  // -------------------------
  // Issue stage
  // -------------------------
  // ageMat[i][j] = 1, means j is older than i
  for (b <- 0 until p(SYS_ALU_NUM)) {
    // -------------------------
    // Select logic using ageMats
    // -------------------------
    val canIssueVec = Wire(Vec(perBankSize, Bool()))
    val readyVec = WireInit(VecInit(
      Seq.fill(perBankSize)(false.B)
    ))

    for (i <- 0 until perBankSize) {
        // check csr readable
        io.csr_readable_check_reqs(b * perBankSize + i).valid := 
            entryRam(b)(i).valid && entryRam(b)(i).has_prev_csr_loc
        io.csr_readable_check_reqs(b * perBankSize + i).rob_loc := 
            entryRam(b)(i).csrLoc
        io.csr_readable_check_reqs(b * perBankSize + i).csr_id := 
            entryRam(b)(i).imm(p(CSRID_WIDTH) - 1, 0)

        val ready = !(entryRam(b)(i).HasRs1 && !entryRam(b)(i).rdy1) && 
                    entryRam(b)(i).valid && 
                    (
                        (
                            io.csr_readable_check_resps(b * perBankSize + i).ready &&
                            io.csr_readable_check_resps(b * perBankSize + i).valid
                        ) || 
                        !entryRam(b)(i).has_prev_csr_loc
                    )
        readyVec(i) := ready
    }

    for(i <- 0 until perBankSize) {
        // exist older ready entries
        val olderReady = (ageMats(b)(i) & readyVec.asUInt).orR
        dontTouch(olderReady)
        canIssueVec(i) := readyVec(i) && !olderReady
    }

    val issueIdx    = PriorityEncoder(canIssueVec)
    val issueEnable = canIssueVec.asUInt.orR && !io.stalls(b) && !io.rob_state

    for (i <- 0 until perBankSize) {
      // 关键改动: 只有 canEnq 时才允许覆盖 entryRam 的有效内容,
      // 否则 deqReady=false 时 allocResp 是全 0, 会被当成 loc=0 写入.
      // flush/deq > enq > update
      when((i.U === issueIdx && canIssueVec(i) && !io.stalls(b)) || io.flush) {
        entryRam(b)(i).valid := false.B
      }
      .elsewhen(canEnq && (i.U === enqLocs(b)(ptrWidth - 1, bankBits)) && enqUops(b).valid && !io.flush) {
        val wakeUp1 = VecInit((0 until wakeUpPortNum).map(j =>
          io.wakeup_signals(j).HasRd && enqUops(b).HasRs1 &&
          io.wakeup_signals(j).pd === enqUops(b).ps1
        )).asUInt.orR
        val wakeUp2 = VecInit((0 until wakeUpPortNum).map(j =>
          io.wakeup_signals(j).HasRd && enqUops(b).HasRs2 &&
          io.wakeup_signals(j).pd === enqUops(b).ps2
        )).asUInt.orR

        val iq_entry = WireInit(0.U.asTypeOf(new SYSIQEntry))
        iq_entry.HasRd            := enqUops(b).HasRd
        iq_entry.branchPredInfo   := enqUops(b).branchPredInfo
        iq_entry.funct3           := enqUops(b).funct3
        iq_entry.funct7           := enqUops(b).funct7
        iq_entry.imm              := enqUops(b).imm
        iq_entry.old_pd           := enqUops(b).old_pd
        iq_entry.opcode           := enqUops(b).opcode
        iq_entry.pc               := enqUops(b).pc
        iq_entry.pd               := enqUops(b).pd
        iq_entry.HasRs1           := enqUops(b).HasRs1
        iq_entry.HasRs2           := enqUops(b).HasRs2
        iq_entry.ps1              := enqUops(b).ps1
        iq_entry.ps2              := enqUops(b).ps2
        iq_entry.rd               := enqUops(b).rd
        iq_entry.rdy1             := !io.busytableVec(enqUops(b).ps1) || wakeUp1 || (enqUops(b).rs1 === 0.U)
        iq_entry.rdy2             := !io.busytableVec(enqUops(b).ps2) || wakeUp2 || (enqUops(b).rs2 === 0.U)
        // iq_entry.rdy1             := !io.busytableVec(enqUops(b).ps1) || (enqUops(b).rs1 === 0.U)
        // iq_entry.rdy2             := !io.busytableVec(enqUops(b).ps2) || (enqUops(b).rs2 === 0.U)
        iq_entry.rs1              := enqUops(b).rs1
        iq_entry.rs2              := enqUops(b).rs2
        iq_entry.valid            := enqUops(b).valid
        iq_entry.FTQId            := enqUops(b).FTQId
        iq_entry.robLoc           := enqUops(b).rob_loc
        iq_entry.csrLoc           := enqUops(b).csr_loc
        iq_entry.has_prev_csr_loc := enqUops(b).has_prev_csr_loc

        entryRam(b)(i) := iq_entry
      }
      .otherwise {
        val wakeUp1 = VecInit((0 until wakeUpPortNum).map(j =>
          io.wakeup_signals(j).HasRd && entryRam(b)(i).HasRs1 &&
          io.wakeup_signals(j).pd === entryRam(b)(i).ps1
        )).asUInt.orR
        val wakeUp2 = VecInit((0 until wakeUpPortNum).map(j =>
          io.wakeup_signals(j).HasRd && entryRam(b)(i).HasRs2 &&
          io.wakeup_signals(j).pd === entryRam(b)(i).ps2
        )).asUInt.orR

        entryRam(b)(i).rdy1 := entryRam(b)(i).rdy1 || wakeUp1 || !io.busytableVec(entryRam(b)(i).ps1)
        entryRam(b)(i).rdy2 := entryRam(b)(i).rdy2 || wakeUp2 || !io.busytableVec(entryRam(b)(i).ps2)
        // entryRam(b)(i).rdy1 := entryRam(b)(i).rdy1 || !io.busytableVec(entryRam(b)(i).ps1)
        // entryRam(b)(i).rdy2 := entryRam(b)(i).rdy2 || !io.busytableVec(entryRam(b)(i).ps2)
        entryRam(b)(i).has_prev_csr_loc := entryRam(b)(i).has_prev_csr_loc &&
            !(
                io.csr_readable_check_resps(b * perBankSize + i).ready &&
                io.csr_readable_check_resps(b * perBankSize + i).valid
            )
      }
    }

    io.sysiq_o(b) := Mux(issueEnable, entryRam(b)(issueIdx), 0.U.asTypeOf(new SYSIQEntry))

    // Write back issued ID to freeIdBuffer
    freeIdBuffer.io.writeReq(b).valid := issueEnable
    freeIdBuffer.io.writeReq(b).id    := Cat(issueIdx, b.U(bankBits.W))   

    val enqUpdateVec = WireInit(VecInit(
      Seq.fill(perBankSize)(false.B)
    ))

    val deqUpdateVec = WireInit(VecInit(
      Seq.fill(perBankSize)(false.B)
    ))

    val hasEnq = WireInit(false.B)
    val hasDeq = WireInit(false.B)

    // Update age matrix
    for (i <- 0 until perBankSize) {
      val enqUpdate = (i.U === enqLocs(b)(ptrWidth - 1, bankBits) && enqUops(b).valid && canEnq)
      val deqUpdate = (canIssueVec(i) && !io.stalls(b))

      enqUpdateVec(i) := enqUpdate
      deqUpdateVec(i) := deqUpdate
    }

    hasEnq := enqUpdateVec.asUInt.orR
    hasDeq := deqUpdateVec.asUInt.orR

    val enqIdx = OHToUInt(enqUpdateVec)
    val deqIdx = OHToUInt(deqUpdateVec)

    when(io.flush) {
      for(j <- 0 until perBankSize) {
        ageMats(b)(j) := 0.U
      }
    }
    .otherwise {
      // has enq, set ageMats(b)(enqIdx) := all valid entries mask, set ageMats(b)(other)(enqIdx) = false.B
      // has deq, set ageMats(b)(deqIdx) := 0, all entries are younger than deqIdx, set ageMats(b)(other)(deqIdx) = false.B
      val enqMask   = Mux(hasEnq, UIntToOH(enqIdx, perBankSize), 0.U(perBankSize.W))
      val deqMask   = Mux(hasDeq, UIntToOH(deqIdx, perBankSize), 0.U(perBankSize.W))
      val validMask = VecInit((0 until perBankSize).map(x => entryRam(b)(x).valid)).asUInt

      for(j <- 0 until perBankSize) {
        when(hasEnq && (j.U === enqIdx)) {
          // 新 entry: 所有 current valid、非自己、非 deq 位置都是 older
          ageMats(b)(j) := validMask & ~enqMask & ~deqMask
        } .otherwise {
          // 其他 entry: 清除 enqIdx 和 deqIdx 位
          ageMats(b)(j) := ageMats(b)(j) & ~enqMask & ~deqMask
        }
      }
    }                 
  }    
}