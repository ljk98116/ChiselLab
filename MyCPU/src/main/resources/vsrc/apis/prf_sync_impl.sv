import "DPI-C" function void prf_sync(
  input int hart_id,
  input int prf_num,
  input int prf_ids[],
  input bit [63:0] prf_values[]
);

module prf_sync_impl #(
  parameter int hart_id = 0,
  parameter int prf_id_width = 12
) (
  input logic io_clock,
  input logic io_reset,
  input logic [(1 << prf_id_width)-1:0][0: 0] io_prf_valids,
  input logic [(1 << prf_id_width)-1:0][63:0] io_prf_values
);

  always @(posedge io_clock) begin
    int prf_ids_arr[(1 << prf_id_width)];
    bit [63:0] prf_values_arr[(1 << prf_id_width)];

    if (!io_reset) begin
      for (int i = 0; i < (1 << prf_id_width); i++) begin
        prf_ids_arr[i] = i;
        prf_values_arr[i] = io_prf_values[i];
      end
      prf_sync(hart_id, (1 << prf_id_width), prf_ids_arr, prf_values_arr);
    end
  end
endmodule