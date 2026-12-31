#pragma once
#include <math.h>
#include <stddef.h>

#include <stdbool.h>
// Validate each 3x3 block as a proper rotation. A reflected frame can have
// orthonormal rows but determinant -1. Check both before accepting a batch.
static bool dk_check_rotations(const float *matrices, size_t n, const float *aux, size_t m, double *summary) {
    if (!summary || !matrices || n != 24*9 || !aux || m != 4) return false;
    for (size_t i = 0; i < m; ++i) if (!isfinite(aux[i])) return false;
    double sum = 0;
    const double tolerance = 1e-4;
    for (size_t i = 0; i < n; i += 9) {
        const float *a = matrices + i;
        for (size_t j = 0; j < 9; ++j) {
            if (!isfinite(a[j]) || fabs(a[j]) > 1.0 + tolerance) return false;
            sum += (i+j+1) * (double)(a[j]);
        }
        for (int r = 0; r < 3; ++r) {
            for (int s = 0; s <= r; ++s) {
                double dot = 0;
                for (int k = 0; k < 3; ++k) dot += (double)(a[3*r+k]) * a[3*s+k];
                if (fabs(dot - (r==s)) > tolerance) return false;
            }
        }
        const double det = a[0]*(a[4]*a[8]-a[5]*a[7]) - a[1]*(a[3]*a[8]-a[5]*a[6])
                         + a[2]*(a[3]*a[7]-a[4]*a[6]);
        if (fabs(det-1.0) > tolerance) return false;
    }
    *summary = sum;
    return true;
}
