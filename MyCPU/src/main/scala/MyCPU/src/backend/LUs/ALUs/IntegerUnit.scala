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
    val op1 = WireInit(0.U(p(DATA_WIDTH).W))
    val op2_origin = WireInit(0.U(p(DATA_WIDTH).W))
    val op2 = WireInit(0.U(p(DATA_WIDTH).W))

    op1 := Mux(io.integer_input_info.is_w_ext, io.integer_input_info.data1(31, 0), io.integer_input_info.data1)
    op2_origin := Mux(
        io.integer_input_info.is_i_type, 
        io.integer_input_info.imm, 
        io.integer_input_info.data2
    )
    op2 := Mux(
        io.integer_input_info.is_w_ext, 
        op2_origin(31, 0), 
        Mux(
            io.integer_input_info.is_i_type, 
            Cat(Fill(32, op2_origin(31)), op2_origin(31, 0)),
            op2_origin
        )
    )

    dontTouch(op2)

    sign_bits := Mux(
        io.integer_input_info.is_w_ext, 
        Cat(op1(31), op2(31)), 
        Cat(op1(p(DATA_WIDTH)-1), op2(p(DATA_WIDTH)-1))
    )

    switch(sign_bits) {
        is("b00".U, "b11".U) {
            less_than := Mux(io.integer_input_info.is_w_ext,
                op1(30, 0) < op2(30, 0),
                op1(p(DATA_WIDTH) - 2, 0) < op2(p(DATA_WIDTH) - 2, 0)
            )
        }
        is("b01".U) {
            less_than := false.B
        }
        is("b10".U) {
            less_than := true.B
        }
    }

    val result = WireInit(0.U(p(DATA_WIDTH).W))
    val resultw = WireInit(0.U(32.W))

    var move_bits = 5
    if(p(DATA_WIDTH) == 64) {
        move_bits = 6
    }

    result := op2
    resultw := op2(31, 0)

    switch(io.integer_input_info.funct3) {
        is(Funct3Val.ADD) {
            when(io.integer_input_info.is_i_type) {
                result := op1 + op2
                resultw := op1(31, 0) + op2(31, 0)
            }.otherwise {
                switch(io.integer_input_info.funct7) {
                    is(Funct7Val.ADD) {
                        result := op1 + op2
                        resultw := op1(31, 0) + op2(31, 0)
                    }
                    is(Funct7Val.SUB) {
                        result := op1 - op2
                        resultw := op1(31, 0) - op2(31, 0)
                    }
                }
            }
        }

        is(Funct3Val.SLL) {
            result := op1 << op2(move_bits - 1, 0)
            resultw := op1(31, 0) << op2(4, 0)
        }

        is(Funct3Val.SRL) {
            switch(io.integer_input_info.funct7) {
                is(Funct7Val.SRL) {
                    result := op1 >> op2(move_bits - 1, 0)
                    resultw := op1(31, 0) >> op2(4, 0)
                }
                is(Funct7Val.SRA) {
                    result := Mux(
                        op1(31), 
                        (op1 >> op2(move_bits - 1, 0)) & 
                        ~(0.U)(p(DATA_WIDTH).W) , 
                        op1 >> op2(move_bits - 1, 0))
                    resultw := Mux(
                        op1(31),
                        (op1(31, 0) >> op2(4, 0)) & ~(0.U)(32.W),
                        op1(31, 0) >> op2(4, 0)
                    )
                }
            }
        }

        is(Funct3Val.SLT) {
            result := Mux(less_than, 1.U, 0.U)
            resultw := Mux(less_than, 1.U, 0.U)
        }

        is(Funct3Val.SLTU) {
            result := Mux(op1 < op2, 1.U, 0.U)
            resultw := Mux(op1(31, 0) < op2(31, 0), 1.U, 0.U)
        }

        is(Funct3Val.XOR) {
            result := op1 ^ op2
            resultw := op1(31, 0) ^ op2(31, 0)
        }

        is(Funct3Val.OR) {
            result := op1 | op2
            resultw := op1(31, 0) | op2(31, 0)
        }

        is(Funct3Val.AND) {
            result := op1 & op2
            resultw := op1(31, 0) & op2(31, 0)
        }
    }


    when(io.integer_input_info.is_auipc) {
        result := op2 + io.integer_input_info.pc
        resultw := op2 + io.integer_input_info.pc(31, 0)
    }
    
    when(io.integer_input_info.is_lui) {
        result := op2
        resultw := op2
    }
    
    io.result := Mux(
        io.integer_input_info.valid, 
        Mux(io.integer_input_info.is_w_ext, Cat(Fill(32, resultw(31)), resultw), result),
        0.U
    )
}