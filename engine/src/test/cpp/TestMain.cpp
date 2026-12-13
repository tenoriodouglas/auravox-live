#include <cstdlib>
#include <new>
#include "TestHarness.h"

namespace test {
std::atomic<bool> gCountAllocations{false};
std::atomic<long> gAllocations{0};
}  // namespace test

void *operator new(std::size_t size) {
    if (test::gCountAllocations.load(std::memory_order_relaxed)) test::gAllocations.fetch_add(1);
    if (void *p = std::malloc(size ? size : 1)) return p;
    throw std::bad_alloc();
}

void *operator new[](std::size_t size) { return operator new(size); }
void operator delete(void *p) noexcept { std::free(p); }
void operator delete[](void *p) noexcept { std::free(p); }
void operator delete(void *p, std::size_t) noexcept { std::free(p); }
void operator delete[](void *p, std::size_t) noexcept { std::free(p); }

int main() {
    int failedCases = 0;
    for (const auto &c : test::registry()) {
        const int before = test::failures();
        c.fn();
        const bool ok = test::failures() == before;
        failedCases += ok ? 0 : 1;
        std::printf("  %s  %s\n", ok ? "ok  " : "FAIL", c.name);
    }
    std::printf("\n%zu cases, %d failed\n", test::registry().size(), failedCases);
    return failedCases == 0 ? EXIT_SUCCESS : EXIT_FAILURE;
}
