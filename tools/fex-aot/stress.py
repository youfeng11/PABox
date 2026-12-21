"""Build extra object-state cases from the existing local world fixture."""
import argparse
from pathlib import Path
import subprocess

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("clang", type=Path)
parser.add_argument("out", type=Path, help="World benchmark directory built with bench.py")
args = parser.parse_args()
src = Path(__file__).resolve().parent / "world"
out = args.out.resolve()
s = (src / "bench.c").read_text(encoding="utf-8")


def change(old, new):
    global s
    if s.count(old) != 1:
        raise ValueError("Unexpected world benchmark layout: " + old)
    s = s.replace(old, new)


change("        for (int i=0; i<48; i++) tick();", "        for (int i=0; i<4; i++) tick();")
change("        for (int j=0; j<5; j++) {", """        for (int j=0; j<128; j++) {
            U4 seed=0xabcd5621U + j*31 + mode*541;
            static const U4 types[]={105,107,120,131,113,110,115,114,371,111,106,104,121,119,0,400,399,0xffffffff,0x80000000,0x7fffffff};
            static const U4 floats[]={0,0x80000000,0x3f333332,0x3f333333,0x3f333334,0x7fc00000,0x7f800000,0xff800000,0x3f800000,0xbf800000,1,0x80000001,0x7f800001,0xffffffff,0};
            for(int ii=0;ii<N;ii++){
                if (ii%5==0 || ii%10==1) continue;
                seed=seed*1664525u+1013904223;
                U8 slot=slots[ii];
                M4(slot+64)=types[(seed>>16)%20];
                M4(slot+0x68)=floats[(seed>>1)%15];
                M4(slot+0x3dc)=floats[(seed>>8)%15];
                M1(slot+0x211)=(seed>>4)&1;
                M1(slot+0xa95)=(seed>>5)&1;
                M4(slot+0x33c)=(seed&64)?0:-1;
                M4(slot+0x340)=(seed&128)?0:-1;
                M4(slot+0x338)=(seed&256)?0:-1;
                M4(slot+0x348)=(seed&512)?0:1;
                active[ii]=(seed&0x3000)!=0;
            }
            M4(world+0x46a4)=(j==0?0:j==1?1:j==2?9:N);""")
change("            for (int i=0; i<120; i++) tick();", "            tick();")
change("            U8 dt=(now()-begin)/120;", "            U8 dt=0;")
change('            printf("WORLD', '''            for (int k=0x48a0; k<0x48c8; k+=4) printf(" %u",M4(world+k));
            printf("\\n");
            printf("WORLD''')
(out / "stress.c").write_text(s, encoding="utf-8")
layout = "-Wl,--section-start=.text=0x600000,--section-start=.fixture=0x1000000,--section-start=.bss=0x3000000"
subprocess.run([args.clang, "--target=x86_64-linux-gnu", "-O3", "-fno-builtin", "-fno-strict-aliasing",
                "-I", src, "-I", out, "-nostdlib", "-fuse-ld=lld", "-no-pie", layout, out / "fixture.S",
                out / "stress.c", out / "libstub.so", "-o", out / "stress"], check=True)
