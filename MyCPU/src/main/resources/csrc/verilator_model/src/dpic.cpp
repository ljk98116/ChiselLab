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
std::unordered_map<size_t, unsigned long long> rats[MAX_HART_ID + 1];
std::unordered_map<size_t, unsigned long long> prfs[MAX_HART_ID + 1];

extern "C" void rat_commit_sync(int hart_id, int areg_num, int valids[], short pds[]) {
  assert(hart_id <= MAX_HART_ID);
  for (int i = 0; i < areg_num; ++i) {
    if (valids[i]) {
      rats[hart_id][i] = (unsigned long long)pds[i];
    }
  }
}

extern "C" void csr_sync(int hart_id, int csr_num,
                         svOpenArrayHandle csr_ids,
                         svOpenArrayHandle csr_values) {
  assert(hart_id <= MAX_HART_ID);

  for (int i = 0; i < csr_num; ++i) {
    int id = *(int *)svGetArrElemPtr1(csr_ids, i);
    svBitVecVal *elem = (svBitVecVal *)svGetArrElemPtr1(csr_values, i);
    uint64_t value = ((uint64_t)elem[1] << 32) | (uint64_t)elem[0];
    csrs[hart_id][id] = value;
  }
}

extern "C" void prf_sync(int hart_id, int prf_num,
                         svOpenArrayHandle prf_ids,
                         svOpenArrayHandle prf_values) {
  assert(hart_id <= MAX_HART_ID);

  for (int i = 0; i < prf_num; ++i) {
    int id = *(int *)svGetArrElemPtr1(prf_ids, i);
    svBitVecVal *elem = (svBitVecVal *)svGetArrElemPtr1(prf_values, i);
    uint64_t value = ((uint64_t)elem[1] << 32) | (uint64_t)elem[0];
    prfs[hart_id][id] = value;
  }
}

extern "C" void commit(int hart_id, int fetch_width, int valids[],
                       unsigned long long pcs[], char rds[], short pds[]) {
  assert(hart_id <= MAX_HART_ID);
  int commit_num = 0;
  for (int i = 0; i < fetch_width; ++i) {
    commit_num += valids[i];
    if (valids[i]) {
      dut_commit_pcs[hart_id][i] = pcs[i];
    }
  }
  dut_commit_nums[hart_id] = commit_num;
}

extern "C" long long mem_read(svBitVecVal *addr, int len) {
  long long ret = 0;
  uint64_t real_addr = (uint64_t)addr[1] << 32 | (uint64_t)addr[0];
  if(real_addr < 0x80000000ULL || real_addr >= 0x80000000ULL + dut_memory.size()) {
    std::cout << "[ERROR]: read dut mem at va: 0x" << std::hex << ((uint64_t)addr[1] << 32 | (uint64_t)addr[0]) << std::dec
              << " is out of range, dut memory size is " << dut_memory.size() << std::endl;
    return ret;
  }
  real_addr -= 0x80000000ULL; // mapping to pa
  std::cout << "read dut mem at va: 0x" << std::hex << ((uint64_t)addr[1] << 32 | (uint64_t)addr[0]) << std::dec
            << ", pa: 0x" << std::hex << real_addr << std::dec
            << ", size: " << len
            << ", dut memory size: " << dut_memory.size() << std::endl;
  assert(real_addr + len <= dut_memory.size());
  std::memcpy(&ret, &dut_memory[real_addr], len);
  return ret;
}

extern "C" void mem_write(svBitVecVal *addr, int len, svBitVecVal *data) {
  uint64_t real_addr = (uint64_t)addr[1] << 32 | (uint64_t)addr[0];
  if(real_addr < 0x80000000ULL || real_addr >= 0x80000000ULL + dut_memory.size()) {
    std::cout << "[ERROR]: read dut mem at va: 0x" << std::hex << ((uint64_t)addr[1] << 32 | (uint64_t)addr[0]) << std::dec
              << " is out of range, dut memory size is " << dut_memory.size() << std::endl;
    return;
  }
  real_addr -= 0x80000000ULL; // mapping to pa
  std::cout << "write dut mem at va: 0x" << std::hex << ((uint64_t)addr[1] << 32 | (uint64_t)addr[0]) << std::dec
            << ", pa: 0x" << std::hex << real_addr << std::dec
            << ", size: " << len
            << ", dut memory size: " << dut_memory.size() << std::endl;
  assert(real_addr + len <= dut_memory.size());
  std::memcpy(&dut_memory[real_addr], &data, len);
}