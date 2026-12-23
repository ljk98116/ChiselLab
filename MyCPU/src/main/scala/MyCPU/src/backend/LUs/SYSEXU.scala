package MyCPU.backend

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

// class SYSEXU(implicit p : Parameters) extends Module {
//     val io = IO(new Bundle {
//         val flush = Input(Bool())
//         val csrs_commit = Input(Vec(new CSRCommitInfo))
//         val stall_from_backpipe = Input(Bool())
//         val sys_item = Input(new SYSEXUInputInfo)
//         val result = Output(new SysResult)  
//     })    

//     val result = WireInit(0.U.asTypeOf(new SysResult))
//     val csr_id = WireInit(0.U(12.W))
//     val op1 = io.sys_item.ps1_data
//     val op2 = io.sys_item.ps2_data

//     // csr regfiles
//     val sstatus = RegInit(0.U(p(DATA_WIDTH).W)) // 0x100
//     val sie = RegInit(0.U(p(DATA_WIDTH).W)) // 0x104
//     val stvec = RegInit(0.U(p(DATA_WIDTH).W)) // 0x105
//     val scounteren = RegInit(0.U(p(DATA_WIDTH).W)) // 0x106

//     val senvcfg = RegInit(0.U(p(DATA_WIDTH).W)) // 0x10A
//     val sscratch = RegInit(0.U(p(DATA_WIDTH).W)) // 0x140
//     val sepc = RegInit(0.U(p(DATA_WIDTH).W)) // 0x141
//     val scause = RegInit(0.U(p(DATA_WIDTH).W)) // 0x142
//     val stval = RegInit(0.U(p(DATA_WIDTH).W)) // 0x143

//     val satp = RegInit(0.U(p(DATA_WIDTH).W)) // 0x180
        
//     val mstatus = RegInit("hA00000000".U(p(DATA_WIDTH).W)) // 0x300

//     val medeleg = RegInit(0.U(p(DATA_WIDTH).W)) // 0x302
//     val mideleg = RegInit(0.U(p(DATA_WIDTH).W)) // 0x303
//     val mie = RegInit(0.U(p(DATA_WIDTH).W)) // 0x304
//     val mtvec = RegInit(0.U(p(DATA_WIDTH).W)) // 0x305

//     val mepc = RegInit(0.U(p(DATA_WIDTH).W)) // 0x341
//     val mcause = RegInit(0.U(p(DATA_WIDTH).W)) // 0x342

//     val pmpcfg0 = RegInit("h1F".U(p(DATA_WIDTH).W)) // 0x3a0

//     val pmpaddr0 = RegInit("h3FFFFFFFFFFFFF".U(p(DATA_WIDTH).W)) // 0x3b0

//     val scontext = RegInit(0.U(p(DATA_WIDTH).W)) // 0x5A8

//     val mnstatus = RegInit(0.U(p(DATA_WIDTH).W)) // 0x744

//     val mhartid = RegInit(0.U(p(DATA_WIDTH).W)) // 0xF14

//     val csr_read_en = WireInit(false.B)
//     val csr_read_id = WireInit(0.U(12.W))
//     val csr_read_data = WireInit(0.U(p(DATA_WIDTH).W))

//     val csr_write_en = WireInit(false.B)
//     val csr_write_id = WireInit(0.U(12.W))
//     val csr_write_data = WireInit(0.U(p(DATA_WIDTH).W))

//     val trap_id = WireInit(0.U(12.W))
//     val is_trap = WireInit(false.B)

//     csr_read_en := false.B
//     csr_read_id := 0.U
//     csr_read_data := 0.U

//     csr_write_en := false.B
//     csr_write_id := 0.U
//     csr_write_data := 0.U

//     csr_id := io.sys_item.imm(11, 0)

//     is_trap := io.sys_item.funct3 === 0.U && io.sys_item.valid
//     trap_id := io.sys_item.imm(11, 0)

//     result.flush_pc := 0.U

//     // to do, add impls
//     switch(io.sys_item.funct3) {
//         is(Funct3Val.CSRRW) {
//             csr_read_en := io.sys_item.valid
//             csr_read_id := csr_id

//             result.result := Mux(
//                 csr_read_en, 
//                 csr_read_data,
//                 0.U
//             )
            
//             csr_write_en := io.sys_item.valid
//             csr_write_id := csr_id
//             csr_write_data := op1
//         }
//         is(Funct3Val.CSRRS) {
//             csr_read_en := io.sys_item.valid
//             csr_read_id := csr_id

//             result.result := Mux(
//                 csr_read_en, 
//                 csr_read_data,
//                 0.U
//             )

//             csr_write_en := io.sys_item.valid
//             csr_write_id := csr_id
//             csr_write_data := Mux(
//                 csr_read_en, 
//                 csr_read_data | op1,
//                 0.U
//             )            
//         }
//         is(Funct3Val.CSRRC) {
//             csr_read_en := io.sys_item.valid
//             csr_read_id := csr_id

//             result.result := Mux(
//                 csr_read_en, 
//                 csr_read_data,
//                 0.U
//             )

//             csr_write_en := io.sys_item.valid
//             csr_write_id := csr_id
//             csr_write_data := Mux(
//                 csr_read_en, 
//                 csr_read_data & ~op1,
//                 0.U
//             )            
//         }
//         is(Funct3Val.CSRRWI) {
//             csr_read_en := io.sys_item.valid
//             csr_read_id := csr_id

//             result.result := Mux(
//                 csr_read_en, 
//                 csr_read_data,
//                 0.U
//             )
            
//             csr_write_en := io.sys_item.valid
//             csr_write_id := csr_id
//             csr_write_data := io.sys_item.rs1
//         }
//         is(Funct3Val.CSRRSI) {
//             csr_read_en := io.sys_item.valid
//             csr_read_id := csr_id

//             result.result := Mux(
//                 csr_read_en, 
//                 csr_read_data,
//                 0.U
//             )

//             csr_write_en := io.sys_item.valid && (io.sys_item.rs1 =/= 0.U)
//             csr_write_id := csr_id
//             csr_write_data := Mux(
//                 csr_read_en, 
//                 csr_read_data | io.sys_item.rs1,
//                 0.U
//             )            
//         }
//         is(Funct3Val.CSRRCI) {
//             csr_read_en := io.sys_item.valid
//             csr_read_id := csr_id

//             result.result := Mux(
//                 csr_read_en, 
//                 csr_read_data,
//                 0.U
//             )

//             csr_write_en := io.sys_item.valid && (io.sys_item.rs1 =/= 0.U)
//             csr_write_id := csr_id
//             csr_write_data := Mux(
//                 csr_read_en, 
//                 csr_read_data & ~io.sys_item.rs1,
//                 0.U
//             )            
//         }                
//     }

//     // trap impl
//     val priv_mode = RegInit("b11".U(2.W)) // default is Machine Mode
//     val next_priv_mode = WireInit(0.U(2.W))

//     val ecall_cause = WireInit(0.U(p(DATA_WIDTH).W))
//     val ebreak_cause = WireInit(0.U(p(DATA_WIDTH).W))
//     val mret_cause = WireInit(0.U(p(DATA_WIDTH).W))
//     val sret_cause = WireInit(0.U(p(DATA_WIDTH).W))

//     val ecall_mstatus = WireInit(0.U(p(DATA_WIDTH).W))
//     val ecall_sstatus = WireInit(0.U(p(DATA_WIDTH).W))

//     val mret_mstatus = WireInit(0.U(p(DATA_WIDTH).W))
//     val sret_sstatus = WireInit(0.U(p(DATA_WIDTH).W))

//     val enter_smode = WireInit(false.B)

//     enter_smode := medeleg(11)

//     ebreak_cause := Mux(
//         is_trap && trap_id === TRAPID.ebreak,
//         Cat(false.B, CAUSE_EXCEPTION_VAL.BreakPoint),
//         0.U
//     )

//     ecall_cause := 0.U
//     switch(priv_mode) {
//         is("b00".U) {
//             ecall_cause := Cat(false.B, CAUSE_EXCEPTION_VAL.EnvCallUMode)
//         }
//         is("b01".U) {
//             ecall_cause := Cat(false.B, CAUSE_EXCEPTION_VAL.EnvCallSMode)
//         }
//         is("b11".U) {
//             ecall_cause := Cat(false.B, CAUSE_EXCEPTION_VAL.EnvCallMMode)
//         }
//     }

//     mret_cause := Mux(
//         priv_mode(1), 
//         mcause, 
//         Cat(mcause(p(DATA_WIDTH) - 1), CAUSE_EXCEPTION_VAL.IllegalInst)
//     )

//     sret_cause := Mux(
//         priv_mode.orR && !mstatus(22), // MStatus TSR == 1, error
//         scause,
//         Cat(scause(p(DATA_WIDTH) - 1), CAUSE_EXCEPTION_VAL.IllegalInst)
//     )

//     // MIE -> MPIE, MIE <- 0
//     ecall_mstatus := Cat(
//         mstatus(p(DATA_WIDTH) - 1, 13),
//         priv_mode, // MPP(12, 11)
//         mstatus(10, 8),
//         mstatus(3), // MPIE <- MIE
//         mstatus(6, 4),
//         false.B, // MIE <- 0
//         mstatus(2, 0)
//     )

//     ecall_sstatus := Cat(
//         sstatus(p(DATA_WIDTH) - 1, 9),
//         priv_mode(0), // SPP, 0: U, 1:S
//         sstatus(7, 6),
//         sstatus(1), // SPIE <- SIE
//         sstatus(4, 2),
//         false.B, // SIE <- 0
//         sstatus(0)
//     )

//     mret_mstatus := Cat(
//         mstatus(p(DATA_WIDTH) - 1, 18),
//         Mux(mstatus(12, 11) === "b11".U, false.B, mstatus(17)), // MPP == MMode ? MPRIV <- 0
//         mstatus(16, 13),
//         "b00".U, // MPP(12, 11) reset to U Mode
//         mstatus(10, 8),
//         true.B, // MPIE <- 1
//         mstatus(6, 4),
//         mstatus(7), // MIE <- MPIE
//         mstatus(2, 0)
//     )

//     sret_sstatus := Cat(
//         sstatus(p(DATA_WIDTH) - 1, 9),
//         false.B, // SPP <- 0
//         sstatus(7, 6),
//         true.B, // SPIE <- 1
//         sstatus(4, 2),
//         sstatus(5), // SIE <- SPIE
//         sstatus(0)
//     )

//     // to do: impl sret/mret
//     next_priv_mode := priv_mode

//     switch(trap_id) {
//         is(TRAPID.ecall) {
//             next_priv_mode := Mux(enter_smode, "b01".U, "b11".U)
//         }
//         is(TRAPID.mret) {
//             next_priv_mode := Mux(is_trap, mstatus(12, 11), priv_mode) // MPP [M/S/U]
//         }
//         is(TRAPID.sret) {
//             next_priv_mode := Mux(is_trap, Cat(false.B, sstatus(8)), priv_mode) // SPP [U/S]
//         }
//     }

//     priv_mode := Mux(is_trap, next_priv_mode, priv_mode)

//     // csr ops
//     switch(csr_read_id) {
//         is(CSRID.sstatus) {
//             csr_read_data := Mux(csr_read_en, sstatus, 0.U)
//         }
//         is(CSRID.sie) {
//             csr_read_data := Mux(csr_read_en, sie, 0.U)
//         }
//         is(CSRID.stvec) {
//             csr_read_data := Mux(csr_read_en, stvec, 0.U)
//         }
//         is(CSRID.scounteren) {
//             csr_read_data := Mux(csr_read_en, scounteren, 0.U)
//         }
//         is(CSRID.senvcfg) {
//             csr_read_data := Mux(csr_read_en, senvcfg, 0.U)
//         }
//         is(CSRID.sscratch) {
//             csr_read_data := Mux(csr_read_en, sscratch, 0.U)
//         }
//         is(CSRID.sepc) {
//             csr_read_data := Mux(csr_read_en, sepc, 0.U)
//         }
//         is(CSRID.scause) {
//             csr_read_data := Mux(csr_read_en, scause, 0.U)
//         }
//         is(CSRID.stval) {
//             csr_read_data := Mux(csr_read_en, stval, 0.U)
//         }
//         is(CSRID.satp) {
//             csr_read_data := Mux(csr_read_en, satp, 0.U)
//         }
//         is(CSRID.mstatus) {
//             csr_read_data := Mux(csr_read_en, mstatus, 0.U)
//         }
//         is(CSRID.medeleg) {
//             csr_read_data := Mux(csr_read_en, medeleg, 0.U)
//         }
//         is(CSRID.mideleg) {
//             csr_read_data := Mux(csr_read_en, mideleg, 0.U)
//         }
//         is(CSRID.mie) {
//             csr_read_data := Mux(csr_read_en, mie, 0.U)
//         }
//         is(CSRID.mtvec) {
//             csr_read_data := Mux(csr_read_en, mtvec, 0.U)
//         }
//         is(CSRID.mepc) {
//             csr_read_data := Mux(csr_read_en, mepc, 0.U)
//         }
//         is(CSRID.mcause) {
//             csr_read_data := Mux(csr_read_en, mcause, 0.U)
//         }
//         is(CSRID.pmpcfg0) {
//             csr_read_data := Mux(csr_read_en, pmpcfg0, 0.U)
//         }
//         is(CSRID.pmpaddr0) {
//             csr_read_data := Mux(csr_read_en, pmpaddr0, 0.U)
//         }    
//         is(CSRID.scontext) {
//             csr_read_data := Mux(csr_read_en, scontext, 0.U)
//         }    
//         is(CSRID.mnstatus) {
//             csr_read_data := Mux(csr_read_en, mnstatus, 0.U)
//         }
//         is(CSRID.mhartid) {
//             csr_read_data := Mux(csr_read_en, mhartid, 0.U)
//         }
//     }

//     when(csr_write_en && csr_write_id === CSRID.sstatus) {
//         sstatus := csr_write_data
//     }
//     .elsewhen(is_trap) {
//         switch(trap_id) {
//             is(TRAPID.ecall) {
//                 sstatus := Mux(enter_smode, ecall_sstatus, sstatus)
//             }
//             is(TRAPID.sret) {
//                 sstatus := Mux(priv_mode.orR && !mstatus(22), sret_sstatus, sstatus)
//             }
//         }
//     }

//     when(csr_write_en && csr_write_id === CSRID.sie) {
//         sie := csr_write_data
//     }

//     when(csr_write_en && csr_write_id === CSRID.stvec) {
//         stvec := csr_write_data
//     }

//     when(csr_write_en && csr_write_id === CSRID.scounteren) {
//         scounteren := csr_write_data
//     }

//     when(csr_write_en && csr_write_id === CSRID.senvcfg) {
//         senvcfg := csr_write_data
//     }

//     when(csr_write_en && csr_write_id === CSRID.sscratch) {
//         sscratch := csr_write_data
//     }

//     when(csr_write_en && csr_write_id === CSRID.sepc) {
//         sepc := csr_write_data
//     }
//     .elsewhen(is_trap && 
//         priv_mode === "b01".U && 
//         (trap_id === TRAPID.ecall || trap_id === TRAPID.ebreak)
//     ) {
//         sepc := io.sys_item.pc
//     }

//     when(csr_write_en && csr_write_id === CSRID.scause) {
//         scause := csr_write_data
//     }
//     .elsewhen(is_trap &&
//         priv_mode === "b01".U 
//     ) {
//         switch(trap_id) {
//             is(TRAPID.ecall) {
//                 scause := ecall_cause
//             }
//             is(TRAPID.ebreak) {
//                 scause := ebreak_cause
//             }
//             is(TRAPID.sret) {
//                 scause := sret_cause
//             }
//         }
//     }
    
//     when(csr_write_en && csr_write_id === CSRID.stval) {
//         stval := csr_write_data
//     }

//     when(csr_write_en && csr_write_id === CSRID.satp) {
//         satp := csr_write_data
//     }

//     when(csr_write_en && csr_write_id === CSRID.mstatus) {
//         mstatus := csr_write_data
//     }
//     .elsewhen(is_trap) {
//         // no debug mode
//         switch(trap_id) {
//             is(TRAPID.ecall) {
//                 // medeleg is 1, update sstatus
//                 mstatus := Mux(enter_smode, mstatus, ecall_mstatus)
//             }
//             is(TRAPID.mret) {
//                 mstatus := mret_mstatus
//             }
//         }
//     }

//     when(csr_write_en && csr_write_id === CSRID.medeleg) {
//         medeleg := csr_write_data
//     }

//     when(csr_write_en && csr_write_id === CSRID.mideleg) {
//         mideleg := csr_write_data
//     }

//     when(csr_write_en && csr_write_id === CSRID.mie) {
//         mie := csr_write_data
//     }

//     when(csr_write_en && csr_write_id === CSRID.mtvec) {
//         mtvec := csr_write_data
//     }

//     when(csr_write_en && csr_write_id === CSRID.mepc) {
//         mepc := csr_write_data
//     }
//     .elsewhen(
//         is_trap && 
//         (trap_id === TRAPID.ecall || trap_id === TRAPID.ebreak) &&
//         priv_mode(1)    
//     ) {
//         mepc := io.sys_item.pc
//     }

//     when(csr_write_en && csr_write_id === CSRID.mcause) {
//         mcause := csr_write_data
//     }
//     .elsewhen(is_trap && priv_mode(1)) {
//         switch(trap_id) {
//             is(TRAPID.ecall) {
//                 mcause := ecall_cause
//             }
//             is(TRAPID.ebreak) {
//                 mcause := ebreak_cause
//             }
//             is(TRAPID.mret) {
//                 mcause := mret_cause
//             }
//         }
//     }

//     when(csr_write_en && csr_write_id === CSRID.pmpcfg0) {
//         pmpcfg0 := csr_write_data
//     }

//     when(csr_write_en && csr_write_id === CSRID.pmpaddr0) {
//         pmpaddr0 := csr_write_data
//     }

//     when(csr_write_en && csr_write_id === CSRID.scontext) {
//         scontext := csr_write_data
//     }

//     when(csr_write_en && csr_write_id === CSRID.mnstatus) {
//         mnstatus := csr_write_data
//     }

//     when(csr_write_en && csr_write_id === CSRID.mhartid) {
//         mhartid := csr_write_data
//     }

//     val mtvec_target = WireInit(0.U(p(ADDR_WIDTH).W))
//     val stvec_target = WireInit(0.U(p(ADDR_WIDTH).W))

//     mtvec_target := Mux(
//         mtvec(0), 
//         Cat(mtvec(p(ADDR_WIDTH) - 1, 2), "b00".U) + (mcause << 2.U),
//         Cat(mtvec(p(ADDR_WIDTH) - 1, 2), "b00".U)
//     )

//     stvec_target := Mux(
//         stvec(0),
//         Cat(stvec(p(ADDR_WIDTH) - 1, 2), "b00".U) + (scause << 2.U),
//         Cat(stvec(p(ADDR_WIDTH) - 1, 2), "b00".U)        
//     )

//     result.valid := io.sys_item.valid
//     result.HasRd := io.sys_item.HasRd
//     result.pd := io.sys_item.pd
//     result.robLoc := io.sys_item.robLoc
//     result.hasPredErr := 
//         result.exceptionType =/= CAUSE_EXCEPTION_VAL.Normal(p(EXCEPTION_WIDTH) - 1, 0) || is_trap
    
//     result.FTQId := io.sys_item.FTQId
    
//     result.exceptionType := CAUSE_EXCEPTION_VAL.Normal(p(EXCEPTION_WIDTH) - 1, 0)
//     switch(trap_id) {
//         is(TRAPID.ecall) {
//             result.exceptionType := 
//                 ecall_cause(p(EXCEPTION_WIDTH) - 1, 0)
//             result.flush_pc := Mux(
//                 next_priv_mode(1), mtvec_target, 
//                 Mux(next_priv_mode(0), stvec_target, 0.U)
//             )
//         }
//         is(TRAPID.ebreak) {
//             result.exceptionType := 
//                 ebreak_cause(p(EXCEPTION_WIDTH) - 1, 0)
//             result.flush_pc := Mux(
//                 next_priv_mode(1), mtvec_target, 
//                 Mux(next_priv_mode(0), stvec_target, 0.U)
//             )
//         }
//         is(TRAPID.mret) {
//             result.exceptionType := Mux(
//                 priv_mode(1), 
//                 CAUSE_EXCEPTION_VAL.Normal(p(EXCEPTION_WIDTH) - 1, 0), 
//                 CAUSE_EXCEPTION_VAL.IllegalInst(p(EXCEPTION_WIDTH) - 1, 0)
//             )
//             result.flush_pc := mepc
//         }
//         is(TRAPID.sret) {
//             result.exceptionType := Mux(
//                 priv_mode.orR && !mstatus(22), // MStatus TSR = 1, error
//                 CAUSE_EXCEPTION_VAL.Normal(p(EXCEPTION_WIDTH) - 1, 0),
//                 CAUSE_EXCEPTION_VAL.IllegalInst(p(EXCEPTION_WIDTH) - 1, 0)
//             )
//             result.flush_pc := sepc
//         }
//     }

//     io.result := result
// }

// only get pd's write result here
// because all CSRRW/S/C insts can read newest csr value now
class SYSEXU(implicit p : Parameters) extends Module {
    val io = IO(new Bundle {
        val flush = Input(Bool())
        val stall_from_backpipe = Input(Bool())
        val sys_item = Input(new SYSEXUInputInfo)
        val csr_read_en = Output(Bool())
        val csr_read_id = Output(UInt(p(CSRID_WIDTH).W))
        val csr_read_data = Input(UInt(p(DATA_WIDTH).W))
        val result = Output(new SysResult)  
    })

    val result = WireInit(0.U.asTypeOf(new SysResult))

    result.HasRd := io.sys_item.HasRd
    result.pd := io.sys_item.pd
    result.result := 0.U
    result.robLoc := io.sys_item.robLoc
    result.valid := io.sys_item.valid && !io.flush && !io.stall_from_backpipe

    io.csr_read_en := false.B
    io.csr_read_id := 0.U

    switch(io.sys_item.funct3) {
        is(Funct3Val.CSRRW) {
            io.csr_read_en := io.sys_item.valid && 
                io.sys_item.rd =/= 0.U
            io.csr_read_id := io.sys_item.imm(p(CSRID_WIDTH) - 1, 0)

            result.result := Mux(
                io.csr_read_en, 
                io.csr_read_data,
                0.U
            )
            result.csr_write_en := io.sys_item.valid
            result.csr_id := io.sys_item.imm(p(CSRID_WIDTH) - 1, 0)
            result.csr_write_data := io.sys_item.ps1_data
        }
        is(Funct3Val.CSRRS) {
            io.csr_read_en := io.sys_item.valid
            io.csr_read_id := io.sys_item.imm(p(CSRID_WIDTH) - 1, 0)

            result.result := Mux(
                io.csr_read_en, 
                io.csr_read_data,
                0.U
            )
            result.csr_write_en := io.sys_item.valid &&
                io.sys_item.rs1 =/= 0.U
            result.csr_id := io.sys_item.imm(p(CSRID_WIDTH) - 1, 0)
            result.csr_write_data := 
                io.sys_item.ps1_data | io.csr_read_data         
        }
        is(Funct3Val.CSRRC) {
            io.csr_read_en := io.sys_item.valid
            io.csr_read_id := io.sys_item.imm(p(CSRID_WIDTH) - 1, 0)

            result.result := Mux(
                io.csr_read_en, 
                io.csr_read_data,
                0.U
            )        
            result.csr_write_en := io.sys_item.valid &&
                io.sys_item.rs1 =/= 0.U
            result.csr_id := io.sys_item.imm(p(CSRID_WIDTH) - 1, 0)
            result.csr_write_data := 
                io.sys_item.ps1_data & ~io.csr_read_data            
        }
        is(Funct3Val.CSRRWI) {
            io.csr_read_en := io.sys_item.valid &&
                io.sys_item.rd =/= 0.U
            io.csr_read_id := io.sys_item.imm(p(CSRID_WIDTH) - 1, 0)

            result.result := Mux(
                io.csr_read_en, 
                io.csr_read_data,
                0.U
            )
            result.csr_write_en := io.sys_item.valid
            result.csr_id := io.sys_item.imm(p(CSRID_WIDTH) - 1, 0)
            result.csr_write_data := io.sys_item.rs1
        }
        is(Funct3Val.CSRRSI) {
            io.csr_read_en := io.sys_item.valid
            io.csr_read_id := io.sys_item.imm(p(CSRID_WIDTH) - 1, 0)

            result.result := Mux(
                io.csr_read_en, 
                io.csr_read_data,
                0.U
            )       
            result.csr_write_en := io.sys_item.valid &&
                io.sys_item.rs1 =/= 0.U
            result.csr_id := io.sys_item.imm(p(CSRID_WIDTH) - 1, 0)
            result.csr_write_data := 
                io.sys_item.ps1_data | io.sys_item.rs1   
        }
        is(Funct3Val.CSRRCI) {
            io.csr_read_en := io.sys_item.valid
            io.csr_read_id := io.sys_item.imm(p(CSRID_WIDTH) - 1, 0)

            result.result := Mux(
                io.csr_read_en, 
                io.csr_read_data,
                0.U
            )
            result.csr_write_en := io.sys_item.valid &&
                io.sys_item.rs1 =/= 0.U
            result.csr_id := io.sys_item.imm(p(CSRID_WIDTH) - 1, 0)
            result.csr_write_data := 
                io.sys_item.ps1_data & ~io.sys_item.rs1                       
        }                
    }    
    
    io.result := result
}