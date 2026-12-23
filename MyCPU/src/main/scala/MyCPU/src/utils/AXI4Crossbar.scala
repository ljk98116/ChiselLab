package MyCPU.utils

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._

class AXI4Crossbar(masterNum: Int, slaveNum: Int)(implicit p: Parameters) extends Module {
  val addrWidth = p(ADDR_WIDTH)
  val dataWidth = p(DATA_WIDTH)
  val idWidth   = 4

  val io = IO(new Bundle {
    // 上游（crossbar 作为 slave 接收请求）
    val slave_axi4s  = Vec(slaveNum,  Flipped(new AXI4(addrWidth, dataWidth, idWidth)))
    // 下游（crossbar 作为 master 发请求）
    val master_axi4s = Vec(masterNum, new AXI4(addrWidth, dataWidth, idWidth))
  })

  val sptrWidth = math.max(1, log2Ceil(slaveNum))
  val mptrWidth = math.max(1, log2Ceil(masterNum))

  // ── 1) 默认零：所有 Output 方向先给默认值 ──
  for (s <- 0 until slaveNum) {
    io.slave_axi4s(s).aw.ready := false.B
    io.slave_axi4s(s).w.ready  := false.B
    io.slave_axi4s(s).b.valid  := false.B
    io.slave_axi4s(s).b.bits   := 0.U.asTypeOf(new AXI4B(idWidth))
    io.slave_axi4s(s).ar.ready := false.B
    io.slave_axi4s(s).r.valid  := false.B
    io.slave_axi4s(s).r.bits   := 0.U.asTypeOf(new AXI4R(dataWidth, idWidth))
  }
  for (m <- 0 until masterNum) {
    io.master_axi4s(m).aw.valid := false.B
    io.master_axi4s(m).aw.bits  := 0.U.asTypeOf(new AXI4Aw(addrWidth, idWidth))
    io.master_axi4s(m).w.valid  := false.B
    io.master_axi4s(m).w.bits   := 0.U.asTypeOf(new AXI4W(dataWidth))
    io.master_axi4s(m).b.ready  := false.B
    io.master_axi4s(m).ar.valid := false.B
    io.master_axi4s(m).ar.bits  := 0.U.asTypeOf(new AXI4Ar(addrWidth, idWidth))
    io.master_axi4s(m).r.ready  := false.B
  }

  // ── 2) 每个下游 master 独立 RR 选一个上游 slave（逻辑与原代码完全一致）──
  val perMHasSel = WireInit(VecInit(Seq.fill(masterNum)(false.B)))
  val perMSelId  = WireInit(VecInit(Seq.fill(masterNum)(0.U(sptrWidth.W))))

  for (m <- 0 until masterNum) {
    val rrCnt = RegInit(0.U(sptrWidth.W))

    val slaveValidMask = Cat((0 until slaveNum).map { s =>
      io.slave_axi4s(s).ar.valid || io.slave_axi4s(s).r.ready ||
      io.slave_axi4s(s).aw.valid || io.slave_axi4s(s).w.valid ||
      io.slave_axi4s(s).b.ready
    }.reverse)

    val hasSel     = slaveValidMask.orR
    val hasHighSel = (slaveValidMask >> (rrCnt + 1.U)).orR
    val selId      = (PriorityEncoder(slaveValidMask >> rrCnt) +& rrCnt)(sptrWidth - 1, 0)

    perMHasSel(m) := hasSel
    perMSelId(m)  := selId

    // rrCnt 更新：**保持原逻辑完全不变**
    val fire = io.master_axi4s(m).aw.fire || io.master_axi4s(m).w.fire ||
               io.master_axi4s(m).b.fire  || io.master_axi4s(m).ar.fire ||
               io.master_axi4s(m).r.fire
    rrCnt := Mux(hasHighSel, (rrCnt +& fire.asUInt)(sptrWidth - 1, 0), 0.U)
  }

  // ── 3) 上游 slave 冲突仲裁：纯组合固定优先级（m 小的优先）──
  val slaveGranted = WireInit(VecInit(Seq.fill(slaveNum)(false.B)))
  val slaveGrantId = WireInit(VecInit(Seq.fill(slaveNum)(0.U(mptrWidth.W))))

  for (s <- 0 until slaveNum) {
    val claimers = VecInit((0 until masterNum).map(m =>
      perMHasSel(m) && perMSelId(m) === s.U
    ))
    slaveGranted(s) := claimers.asUInt.orR
    slaveGrantId(s) := PriorityEncoder(claimers)
  }

  // ── 4) 前向：上游 slave → 下游 master（只有被 grant 的 m 能看到）──
  for (m <- 0 until masterNum) {
    val mySlaveId = perMSelId(m)

    // 检查"我是否被 grant"（纯组合）
    val myGranted = WireInit(false.B)
    for (s <- 0 until slaveNum) {
      when (mySlaveId === s.U) {
        myGranted := slaveGranted(s) && (slaveGrantId(s) === m.U)
      }
    }

    io.master_axi4s(m).aw.valid := myGranted && io.slave_axi4s(mySlaveId).aw.valid
    io.master_axi4s(m).aw.bits  := Mux(myGranted, io.slave_axi4s(mySlaveId).aw.bits,
                                      0.U.asTypeOf(new AXI4Aw(addrWidth, idWidth)))
    io.master_axi4s(m).w.valid  := myGranted && io.slave_axi4s(mySlaveId).w.valid
    io.master_axi4s(m).w.bits   := Mux(myGranted, io.slave_axi4s(mySlaveId).w.bits,
                                      0.U.asTypeOf(new AXI4W(dataWidth)))
    io.master_axi4s(m).b.ready  := myGranted && io.slave_axi4s(mySlaveId).b.ready
    io.master_axi4s(m).ar.valid := myGranted && io.slave_axi4s(mySlaveId).ar.valid
    io.master_axi4s(m).ar.bits  := Mux(myGranted, io.slave_axi4s(mySlaveId).ar.bits,
                                      0.U.asTypeOf(new AXI4Ar(addrWidth, idWidth)))
    io.master_axi4s(m).r.ready  := myGranted && io.slave_axi4s(mySlaveId).r.ready
  }

  // ── 5) 后向：下游 master → 上游 slave ──
  for (s <- 0 until slaveNum) {
    when (slaveGranted(s)) {
      val gm = slaveGrantId(s)
      io.slave_axi4s(s).aw.ready := io.master_axi4s(gm).aw.ready
      io.slave_axi4s(s).w.ready  := io.master_axi4s(gm).w.ready
      io.slave_axi4s(s).b.valid  := io.master_axi4s(gm).b.valid
      io.slave_axi4s(s).b.bits   := io.master_axi4s(gm).b.bits
      io.slave_axi4s(s).ar.ready := io.master_axi4s(gm).ar.ready
      io.slave_axi4s(s).r.valid  := io.master_axi4s(gm).r.valid
      io.slave_axi4s(s).r.bits   := io.master_axi4s(gm).r.bits
    }
  }
}