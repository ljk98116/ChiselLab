#ifndef DUTMODEL_MEMORY_HPP
#define DUTMODEL_MEMORY_HPP

#include <cstdint>
#include <cstddef>
#include <cstring>

namespace emulator {
  enum class MemType: int32_t {
    MEM_TYPE_RAM,
    MEM_TYPE_ROM,
    MEM_TYPE_SRAM,
    MEM_TYPE_LUTRAM
  };

  struct RAM {
    explicit RAM(const char *name, MemType type, size_t depth, size_t width)
      : type(type), depth(depth), width(width) {
      strncpy(this->name, name, sizeof(this->name));
      this->name[sizeof(this->name) - 1] = '\0';
      size_ = depth * width / 8;
      content_ = new uint8_t[size_]();
    }
    ~RAM() {
      delete[] content_;
    }
    char name[64];
    MemType type;
    size_t depth;
    size_t width;
    uint8_t *content_;
    size_t size_;
  };
  
}
#endif