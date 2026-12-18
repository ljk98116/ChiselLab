#include <dpic.hpp>

#include <svdpi.h>
#include <cassert>
#include <cstring>
#include <climits>
#include <cstdio>
#include <algorithm>
#include <iostream>

size_t dut_commit_nums[MAX_HART_ID + 1];
unsigned long long dut_commit_pcs[MAX_HART_ID + 1][MAX_FETCH_WIDTH];

unsigned long long dut_gprs[MAX_HART_ID + 1][32];
std::vector<uint8_t> dut_memory;

std::unordered_map<size_t, unsigned long long> csrs[MAX_HART_ID + 1];

extern "C" void commit(
  int hart_id, 
  int allow_commit,
  int fetch_width, 
  svOpenArrayHandle valids,
  svOpenArrayHandle hasrds,
  svOpenArrayHandle pcs, 
  svOpenArrayHandle rds,
  svOpenArrayHandle results
) {
  assert(hart_id <= MAX_HART_ID);
  // when allow_commit is 0, clear dut commit state at hart_id 
  if(allow_commit) {
    int *real_valids = (int*)svGetArrayPtr(valids);
    int *real_rds = (int*)svGetArrayPtr(rds);
    int *real_hasrds = (int*)svGetArrayPtr(hasrds);
    int commit_num = 0;
    for(int i = 0; i < fetch_width; ++i) {
      svBitVecVal *pcElem = (svBitVecVal*)svGetArrElemPtr(pcs, i);
      svBitVecVal *resultElem = (svBitVecVal*)svGetArrElemPtr(results, i);

      uint64_t pc = (uint64_t)pcElem[1] << 32 | (uint64_t)pcElem[0];
      uint64_t result = (uint64_t)resultElem[1] << 32 | (uint64_t)resultElem[0];

      if(real_valids[i]) {
        dut_commit_pcs[hart_id][commit_num] = pc;
        if(real_hasrds[i] && real_rds[i] > 0 && real_rds[i] < 32) {
          dut_gprs[hart_id][real_rds[i]] = result;
        }
        ++commit_num;
      }
    }
    dut_commit_nums[hart_id] = commit_num;
  }
  else {
    memset(dut_commit_pcs[hart_id], 0, sizeof(uint64_t) * MAX_FETCH_WIDTH);
    dut_commit_nums[hart_id] = 0;
  }
}

extern "C" long long mem_read(svBitVecVal *addr, int len) {
  long long ret = 0;
  uint64_t real_addr = (uint64_t)addr[1] << 32 | (uint64_t)addr[0];
  if(real_addr < 0x80000000ULL || real_addr >= 0x80000000ULL + dut_memory.size()) {
    // std::cout << "[ERROR]: read dut mem at va: 0x" << std::hex << ((uint64_t)addr[1] << 32 | (uint64_t)addr[0]) << std::dec
    //           << " is out of range, dut memory size is " << dut_memory.size() << std::endl;
    return ret;
  }
  real_addr -= 0x80000000ULL; // mapping to pa
  // std::cout << "read dut mem at va: 0x" << std::hex << ((uint64_t)addr[1] << 32 | (uint64_t)addr[0]) << std::dec
  //           << ", pa: 0x" << std::hex << real_addr << std::dec
  //           << ", size: " << len
  //           << ", dut memory size: " << dut_memory.size() << std::endl;
  assert(real_addr + len <= dut_memory.size());
  std::memcpy(&ret, &dut_memory[real_addr], len);
  return ret;
}

extern "C" void mem_write(svBitVecVal *addr, int len, svBitVecVal *data) {
  uint64_t real_addr = (uint64_t)addr[1] << 32 | (uint64_t)addr[0];
  if(real_addr < 0x80000000ULL || real_addr >= 0x80000000ULL + dut_memory.size()) {
    // std::cout << "[ERROR]: read dut mem at va: 0x" << std::hex << ((uint64_t)addr[1] << 32 | (uint64_t)addr[0]) << std::dec
    //           << " is out of range, dut memory size is " << dut_memory.size() << std::endl;
    return;
  }
  real_addr -= 0x80000000ULL; // mapping to pa
  // std::cout << "write dut mem at va: 0x" << std::hex << ((uint64_t)addr[1] << 32 | (uint64_t)addr[0]) << std::dec
  //           << ", pa: 0x" << std::hex << real_addr << std::dec
  //           << ", size: " << len
  //           << ", dut memory size: " << dut_memory.size() << std::endl;
  assert(real_addr + len <= dut_memory.size());
  std::memcpy(&dut_memory[real_addr], &data, len);
}

extern "C" void csr_write(int hart_id, int csr_id, svBitVecVal *data) {
  assert(hart_id <= MAX_HART_ID);
  uint64_t value = (uint64_t)data[1] << 32 | (uint64_t)data[0];
  csrs[hart_id][csr_id] = value;
}