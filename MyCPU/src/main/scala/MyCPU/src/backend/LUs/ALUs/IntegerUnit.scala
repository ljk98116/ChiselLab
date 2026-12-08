package MyCPU.backend

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

class IntegerUnit(implicit p: Parameters) extends Module {
    val io = IO(new Bundle {
        val integer_input_info = Input(new IntegerUnitInputInfo)
        val result = Output(UInt(p(DATA_WIDTH).W))
    })

    val sign_bits = WireInit(0.U(2.W))
    val less_than = WireInit(false.B)

    val op1 = io.integer_input_info.data1
    val op2 = Mux(io.integer_input_info.is_i_type, io.integer_input_info.imm, io.integer_input_info.data2)

    sign_bits := Cat(
        op1(p(DATA_WIDTH)-1), 
        op2(p(DATA_WIDTH)-1)
    )

    switch(sign_bits) {
        is("b00".U, "b11".U) {
            less_than := op1(p(DATA_WIDTH) - 2, 0) < 
                op2(p(DATA_WIDTH) - 2, 0)
        }
        is("b01".U) {
            less_than := false.B
        }
        is("b10".U) {
            less_than := true.B
        }
    }

    val result = WireInit(0.U(p(DATA_WIDTH).W))
    result := op2

    switch(io.integer_input_info.funct3) {
        is(Funct3Val.ADD) {
            switch(io.integer_input_info.funct7) {
                is(Funct7Val.ADD) {
                    result := op1 + op2
                }
                is(Funct7Val.SUB) {
                    result := op1 - op2
                }
            }
        }

        is(Funct3Val.SLL) {
            result := op1 << op2(4, 0)
        }

        is(Funct3Val.SRL) {
            switch(io.integer_input_info.funct7) {
                is(Funct7Val.SRL) {
                    result := op1 >> op2(4, 0)
                }
                is(Funct7Val.SRA) {
                    result := Mux(
                        op1(31), 
                        (op1 >> op2(4, 0)) & 
                        ~(0.U)(p(DATA_WIDTH).W) , 
                        op1 >> op2(4, 0))
                }
            }
        }

        is(Funct3Val.SLT) {
            result := Mux(less_than, 1.U, 0.U)
        }

        is(Funct3Val.SLTU) {
            result := Mux(op1 < op2, 1.U, 0.U)
        }

        is(Funct3Val.XOR) {
            result := op1 ^ op2
        }

        is(Funct3Val.OR) {
            result := op1 | op2
        }

        is(Funct3Val.AND) {
            result := op1 & op2
        }
    }

    when(io.integer_input_info.is_auipc) {
        result := io.integer_input_info.imm + io.integer_input_info.pc
    }
    
    when(io.integer_input_info.is_lui) {
        result := io.integer_input_info.imm
    }
    
    io.result := Mux(io.integer_input_info.valid, result, 0.U)
}