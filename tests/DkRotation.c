#include <assert.h>
#include <stdio.h>
#include "dk_rotation.h"

int main(void) {
    float rotations[216] = {0}, extra[4] = {0};
    double sum = -1;
    for (size_t i = 0; i < 216; i += 9)
        rotations[i] = rotations[i+4] = rotations[i+8] = 1.0f;
    assert(!dk_check_rotations(NULL,216,extra,4,&sum));
    assert(!dk_check_rotations(rotations,216,NULL,4,&sum));
    assert(!dk_check_rotations(rotations,216,extra,4,NULL));
    for (size_t i=0; i<216; ++i)
        assert(!dk_check_rotations(rotations,i,extra,4,&sum));
    for (size_t i=0; i<4; ++i) {
        assert(!dk_check_rotations(rotations,216,extra,i,&sum));
        extra[i]=NAN;
        assert(!dk_check_rotations(rotations,216,extra,4,&sum));
        extra[i]=0;
    }
    assert(sum==-1 && dk_check_rotations(rotations,216,extra,4,&sum));
    for (size_t i=0; i<216; ++i) {
        float old=rotations[i];
        rotations[i]=i%2?INFINITY:NAN;
        assert(!dk_check_rotations(rotations,216,extra,4,&sum));
        rotations[i]=old;
    }
    for (size_t i=0; i<216; i+=9) {
        rotations[i]=-1;
        assert(!dk_check_rotations(rotations,216,extra,4,&sum));
        rotations[i]=1;
        rotations[i+1]=0.001f;
        assert(!dk_check_rotations(rotations,216,extra,4,&sum));
        rotations[i]=rotations[i+4]=0;
        rotations[i+1]=-1;
        rotations[i+3]=1;
        assert(dk_check_rotations(rotations,216,extra,4,&sum));
    }
    puts("PASS DK 24 rotation blocks, rejecting truncated, nonfinite, reflected and skewed inputs");
    return 0;
}
