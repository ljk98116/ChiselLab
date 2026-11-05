#ifndef VERILATOR_MODEL_DPIC_HPP_
#define VERILATOR_MODEL_DPIC_HPP_

#include <unordered_map>
#include <vector>
#include <string>
#include <cstdint>
#include <cstring>

#define MAX_HART_ID 3
#define MAX_FETCH_WIDTH 8

#define VISABLE __attribute__((visibility("default")))

extern "C" {
  extern unsigned long long dut_gprs[MAX_HART_ID + 1][32];
  extern std::vector<uint8_t> dut_memory;
  extern size_t dut_commit_nums[MAX_HART_ID + 1];
  extern unsigned long long dut_commit_pcs[MAX_HART_ID + 1][MAX_FETCH_WIDTH];
  extern std::unordered_map<size_t, unsigned long long> prfs[MAX_HART_ID + 1];

  extern std::unordered_map<size_t, unsigned long long> csrs[MAX_HART_ID + 1];
  extern std::unordered_map<size_t, unsigned long long> rats[MAX_HART_ID + 1];
}

#endif // VERILATOR_MODEL_DPIC_HPP_