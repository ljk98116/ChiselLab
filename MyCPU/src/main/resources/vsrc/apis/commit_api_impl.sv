import "DPI-C" function void commit(
  input int hart_id,
  input int fetch_width,
  input int valids[],
  input bit [63:0] pcs[],
  input bit [7:0] rds[],
  input shortint pds[]
);

module commit_api_impl #(
  parameter int addr_width = 32,
  parameter int areg_id_width = 5,
  parameter int preg_id_width = 7,
  parameter int fetch_width = 4,
  parameter int hart_id = 0
) (
  input logic io_clock,
  input logic io_reset,
  input logic [fetch_width-1:0] io_valids,
  input logic [fetch_width-1:0][addr_width-1:0] io_pcs,
  input logic [fetch_width-1:0][areg_id_width-1:0] io_rds,
  input logic [fetch_width-1:0][preg_id_width-1:0] io_pds
);
  always @(posedge io_clock) begin
    int valids_arr[fetch_width];
    bit [63:0] pcs_arr[fetch_width];
    bit [7:0] rds_arr[fetch_width];
    shortint pds_arr[fetch_width];

    if (!io_reset && (|io_valids)) begin
      for (int i = 0; i < fetch_width; i++) begin
        valids_arr[i] = io_valids[i];
        pcs_arr[i]    = {{(64-addr_width){1'b0}}, io_pcs[i]};
        rds_arr[i]    = {{(7-areg_id_width){1'b0}}, io_rds[i]};
        pds_arr[i]    = io_pds[i];
      end
      commit(hart_id, fetch_width, valids_arr, pcs_arr, rds_arr, pds_arr);
    end
  end
endmodule