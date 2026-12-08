import "DPI-C" function void csr_write(
  input int hart_id,
  input int csr_id,
  input bit [63:0] data
);

module csr_write_api_impl #(
  parameter data_width = 1,
  parameter csr_id_width = 1,
  parameter hart_id = 0
)(
  input logic io_clock,
  input logic io_reset,
  input logic io_en,
  input logic [csr_id_width - 1: 0] io_csr_id,
  input logic [data_width - 1: 0] io_csr_value
);
  always @(posedge io_clock) begin
    if(!io_reset && io_en) begin
      csr_write(hart_id, io_csr_id, io_csr_value);
    end
  end

endmodule
