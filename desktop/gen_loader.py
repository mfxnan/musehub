import sys
data = open(sys.argv[1], 'rb').read()
with open(sys.argv[2], 'w') as f:
    f.write('// Dihasilkan build dari WebView2Loader.dll (Microsoft.Web.WebView2 NuGet).\n')
    f.write('static const unsigned char kLoaderDll[] = {')
    f.write(','.join(str(b) for b in data))
    f.write('};\nstatic const unsigned int kLoaderDllLen = %d;\n' % len(data))
