module internal_sram_impl #(
  parameter string name = "",
  parameter int idx_width = 1,
  parameter int data_width = 1,
  parameter int depth = 1
) (
  input logic io_clock,
  input logic io_reset,
  input logic io_en,
  input logic io_wen,
  input logic [idx_width - 1: 0] io_raddr,
  input logic [idx_width - 1: 0] io_waddr,
  input logic [data_width - 1: 0] io_mask,
  input logic [data_width - 1: 0] io_wdata,
  output logic [data_width - 1: 0] io_rdata
);

  reg [idx_width - 1: 0] raddr;
  always @(posedge io_clock) begin
    if(io_reset || io_wen) begin
      raddr <= 0;
    end
    else begin
      raddr <= io_raddr;
    end
  end

// `ifdef SIMFLAG
//   initial begin
//     sram_register(0, name, data_width, 0, depth);
//   end
//   always @(posedge io_clock) begin
//     if(!io_reset && io_en && io_wen) begin
//       sram_write(0, name, io_waddr, io_mask, io_wdata);
//     end
//   end
//   always_comb begin
//     io_rdata = '0;
//     if(io_en) begin
//       sram_read(0, name, raddr, io_mask, io_rdata);
//     end
//   end
// `else
  reg [data_width - 1: 0] sram[0: depth - 1];
  always @(posedge io_clock) begin
    if(io_reset) begin
      integer i;
      for(i = 0; i < depth; i = i + 1) begin
        sram[i] = 0;
      end
    end
    else if(io_en && io_wen) begin
      sram[io_waddr] <= (sram[io_waddr] & ~io_mask) | (io_wdata & io_mask);
    end
  end
  assign io_rdata = sram[raddr];
// `endif

endmodule