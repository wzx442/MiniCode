package com.mewcode.sandbox.windows;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.BaseTSD;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinNT;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.platform.win32.WinNT.HANDLEByReference;
import com.sun.jna.platform.win32.WinNT.PSID;
import com.sun.jna.platform.win32.WinNT.PSIDByReference;
import com.sun.jna.platform.win32.WinNT.HRESULT;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** Minimal lazy-loaded wide-character Windows API surface used by the sandbox. */
public final class WindowsNativeApi {
    private WindowsNativeApi() {}

    public static final int EXTENDED_STARTUPINFO_PRESENT = 0x00080000;
    public static final int CREATE_UNICODE_ENVIRONMENT = 0x00000400;
    public static final int CREATE_SUSPENDED = 0x00000004;
    public static final int STARTF_USESTDHANDLES = 0x00000100;
    public static final int HANDLE_FLAG_INHERIT = 0x00000001;
    public static final int PROC_THREAD_ATTRIBUTE_HANDLE_LIST = 0x00020002;
    public static final int PROC_THREAD_ATTRIBUTE_SECURITY_CAPABILITIES = 0x00020009;
    public static final int JOB_OBJECT_EXTENDED_LIMIT_INFORMATION = 9;
    public static final int JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE = 0x00002000;
    public static final int WAIT_OBJECT_0 = 0;
    public static final int WAIT_TIMEOUT = 0x00000102;
    public static final int STILL_ACTIVE = 259;
    public static final int ERROR_BROKEN_PIPE = 109;
    public static final int ERROR_INSUFFICIENT_BUFFER = 122;
    public static final int STD_INPUT_HANDLE = -10;
    public static final int GENERIC_READ = 0x80000000;
    public static final int FILE_SHARE_READ_WRITE = 0x00000003;
    public static final int OPEN_EXISTING = 3;
    public static final int FILE_ATTRIBUTE_NORMAL = 0x00000080;

    public interface Kernel32Ex extends StdCallLibrary {
        boolean CreatePipe(HANDLEByReference read, HANDLEByReference write,
                           WinBase.SECURITY_ATTRIBUTES attributes, int size);
        boolean SetHandleInformation(HANDLE handle, int mask, int flags);
        HANDLE CreateFileW(WString fileName, int desiredAccess, int shareMode,
                           WinBase.SECURITY_ATTRIBUTES securityAttributes, int creationDisposition,
                           int flagsAndAttributes, HANDLE templateFile);
        boolean InitializeProcThreadAttributeList(Pointer list, int count, int flags,
                                                  SizeTByReference size);
        boolean UpdateProcThreadAttribute(Pointer list, int flags, Pointer attribute,
                                          Pointer value, BaseTSD.SIZE_T size,
                                          Pointer previousValue, Pointer returnSize);
        void DeleteProcThreadAttributeList(Pointer list);
        boolean CreateProcessW(String applicationName, char[] commandLine,
                               WinBase.SECURITY_ATTRIBUTES processAttributes,
                               WinBase.SECURITY_ATTRIBUTES threadAttributes,
                               boolean inheritHandles, WinDef.DWORD creationFlags, Pointer environment,
                               String currentDirectory, STARTUPINFOEX startupInfo,
                               WinBase.PROCESS_INFORMATION processInformation);
        HANDLE CreateJobObjectW(Pointer attributes, WString name);
        HANDLE CreateMutexW(Pointer attributes, boolean initialOwner, WString name);
        boolean ReleaseMutex(HANDLE mutex);
        boolean SetInformationJobObject(HANDLE job, int informationClass,
                                        Structure information, int informationLength);
        boolean AssignProcessToJobObject(HANDLE job, HANDLE process);
        int ResumeThread(HANDLE thread);
        int WaitForSingleObject(HANDLE handle, int milliseconds);
        boolean GetExitCodeProcess(HANDLE process, IntByReference exitCode);
        boolean TerminateJobObject(HANDLE job, int exitCode);
        boolean TerminateProcess(HANDLE process, int exitCode);
        boolean ReadFile(HANDLE file, byte[] buffer, int bytesToRead,
                         IntByReference bytesRead, Pointer overlapped);
        boolean CloseHandle(HANDLE handle);
        HANDLE GetStdHandle(int standardHandle);
        int GetCurrentProcessId();
        boolean ProcessIdToSessionId(int processId, IntByReference sessionId);
        Pointer LocalFree(Pointer memory);
    }

    public interface UserenvEx extends StdCallLibrary {
        HRESULT CreateAppContainerProfile(WString name, WString displayName, WString description,
                                          Pointer capabilities, int capabilityCount,
                                          PSIDByReference appContainerSid);
        HRESULT DeleteAppContainerProfile(WString name);
        HRESULT GetAppContainerFolderPath(WString sid, PointerByReference path);
    }

    public interface Advapi32Ex extends StdCallLibrary {
        Pointer FreeSid(PSID sid);
        int GetNamedSecurityInfoW(WString objectName, int objectType, int securityInfo,
                                  PointerByReference owner, PointerByReference group,
                                  PointerByReference dacl, PointerByReference sacl,
                                  PointerByReference securityDescriptor);
        int SetEntriesInAclW(int count, EXPLICIT_ACCESS[] entries, Pointer oldAcl,
                             PointerByReference newAcl);
        int SetNamedSecurityInfoW(WString objectName, int objectType, int securityInfo,
                                  Pointer owner, Pointer group, Pointer dacl, Pointer sacl);
        boolean GetAclInformation(Pointer acl, ACL_SIZE_INFORMATION information,
                                  int informationLength, int informationClass);
        boolean ConvertStringSecurityDescriptorToSecurityDescriptorW(WString descriptor,
                                  int revision, PointerByReference securityDescriptor,
                                  IntByReference securityDescriptorSize);
    }

    public interface NtdllEx extends StdCallLibrary {
        int NtCreateDirectoryObject(HANDLEByReference directoryHandle, int desiredAccess,
                                    OBJECT_ATTRIBUTES objectAttributes);
    }

    private static final class Holder {
        static final Kernel32Ex KERNEL32 = Native.load("kernel32", Kernel32Ex.class, W32APIOptions.UNICODE_OPTIONS);
        static final UserenvEx USERENV = Native.load("userenv", UserenvEx.class, W32APIOptions.UNICODE_OPTIONS);
        static final Advapi32Ex ADVAPI32 = Native.load("advapi32", Advapi32Ex.class, W32APIOptions.UNICODE_OPTIONS);
        static final NtdllEx NTDLL = Native.load("ntdll", NtdllEx.class, W32APIOptions.UNICODE_OPTIONS);
    }

    public static Kernel32Ex kernel32() { return Holder.KERNEL32; }
    public static UserenvEx userenv() { return Holder.USERENV; }
    public static Advapi32Ex advapi32() { return Holder.ADVAPI32; }
    public static NtdllEx ntdll() { return Holder.NTDLL; }

    @Structure.FieldOrder({"cb", "lpReserved", "lpDesktop", "lpTitle", "dwX", "dwY", "dwXSize",
            "dwYSize", "dwXCountChars", "dwYCountChars", "dwFillAttribute", "dwFlags",
            "wShowWindow", "cbReserved2", "lpReserved2", "hStdInput", "hStdOutput", "hStdError",
            "lpAttributeList"})
    public static class STARTUPINFOEX extends Structure {
        public WinDef.DWORD cb;
        public String lpReserved;
        public String lpDesktop;
        public String lpTitle;
        public WinDef.DWORD dwX;
        public WinDef.DWORD dwY;
        public WinDef.DWORD dwXSize;
        public WinDef.DWORD dwYSize;
        public WinDef.DWORD dwXCountChars;
        public WinDef.DWORD dwYCountChars;
        public WinDef.DWORD dwFillAttribute;
        public int dwFlags;
        public WinDef.WORD wShowWindow;
        public WinDef.WORD cbReserved2;
        public com.sun.jna.ptr.ByteByReference lpReserved2;
        public HANDLE hStdInput;
        public HANDLE hStdOutput;
        public HANDLE hStdError;
        public Pointer lpAttributeList;
    }

    @Structure.FieldOrder({"AppContainerSid", "Capabilities", "CapabilityCount", "Reserved"})
    public static class SECURITY_CAPABILITIES extends Structure {
        public Pointer AppContainerSid;
        public Pointer Capabilities;
        public WinDef.DWORD CapabilityCount;
        public WinDef.DWORD Reserved;
    }

    @Structure.FieldOrder({"Sid", "Attributes"})
    public static class SID_AND_ATTRIBUTES extends Structure {
        public Pointer Sid;
        public int Attributes;
    }

    @Structure.FieldOrder({"pMultipleTrustee", "MultipleTrusteeOperation", "TrusteeForm",
            "TrusteeType", "ptstrName"})
    public static class TRUSTEE extends Structure {
        public Pointer pMultipleTrustee;
        public int MultipleTrusteeOperation;
        public int TrusteeForm;
        public int TrusteeType;
        public Pointer ptstrName;
    }

    @Structure.FieldOrder({"grfAccessPermissions", "grfAccessMode", "grfInheritance", "Trustee"})
    public static class EXPLICIT_ACCESS extends Structure {
        public int grfAccessPermissions;
        public int grfAccessMode;
        public int grfInheritance;
        public TRUSTEE Trustee = new TRUSTEE();
    }

    @Structure.FieldOrder({"AceCount", "AclBytesInUse", "AclBytesFree"})
    public static class ACL_SIZE_INFORMATION extends Structure {
        public int AceCount;
        public int AclBytesInUse;
        public int AclBytesFree;
    }

    @Structure.FieldOrder({"Length", "MaximumLength", "Buffer"})
    public static class UNICODE_STRING extends Structure {
        public short Length;
        public short MaximumLength;
        public Pointer Buffer;
        private Memory storage;
        public UNICODE_STRING(String value) {
            storage = new Memory((long) (value.length() + 1) * 2);
            storage.setWideString(0, value);
            Buffer = storage;
            Length = (short) (value.length() * 2);
            MaximumLength = (short) ((value.length() + 1) * 2);
            write();
        }
    }

    @Structure.FieldOrder({"Length", "RootDirectory", "ObjectName", "Attributes",
            "SecurityDescriptor", "SecurityQualityOfService"})
    public static class OBJECT_ATTRIBUTES extends Structure {
        public int Length;
        public HANDLE RootDirectory;
        public Pointer ObjectName;
        public int Attributes;
        public Pointer SecurityDescriptor;
        public Pointer SecurityQualityOfService;
    }

    @Structure.FieldOrder({"PerProcessUserTimeLimit", "PerJobUserTimeLimit", "LimitFlags",
            "MinimumWorkingSetSize", "MaximumWorkingSetSize", "ActiveProcessLimit", "Affinity",
            "PriorityClass", "SchedulingClass"})
    public static class JOBOBJECT_BASIC_LIMIT_INFORMATION extends Structure {
        public WinNT.LARGE_INTEGER PerProcessUserTimeLimit;
        public WinNT.LARGE_INTEGER PerJobUserTimeLimit;
        public WinDef.DWORD LimitFlags;
        public BaseTSD.SIZE_T MinimumWorkingSetSize;
        public BaseTSD.SIZE_T MaximumWorkingSetSize;
        public WinDef.DWORD ActiveProcessLimit;
        public BaseTSD.ULONG_PTR Affinity;
        public WinDef.DWORD PriorityClass;
        public WinDef.DWORD SchedulingClass;
    }

    @Structure.FieldOrder({"BasicLimitInformation", "IoInfo", "ProcessMemoryLimit", "JobMemoryLimit",
            "PeakProcessMemoryUsed", "PeakJobMemoryUsed"})
    public static class JOBOBJECT_EXTENDED_LIMIT_INFORMATION extends Structure {
        public JOBOBJECT_BASIC_LIMIT_INFORMATION BasicLimitInformation = new JOBOBJECT_BASIC_LIMIT_INFORMATION();
        public WinNT.IO_COUNTERS IoInfo = new WinNT.IO_COUNTERS();
        public BaseTSD.SIZE_T ProcessMemoryLimit;
        public BaseTSD.SIZE_T JobMemoryLimit;
        public BaseTSD.SIZE_T PeakProcessMemoryUsed;
        public BaseTSD.SIZE_T PeakJobMemoryUsed;
    }

    public static final class SizeTByReference extends com.sun.jna.ptr.ByReference {
        public SizeTByReference() { super(Native.SIZE_T_SIZE); }
        public BaseTSD.SIZE_T getValue() {
            return new BaseTSD.SIZE_T(Native.SIZE_T_SIZE == 8 ? getPointer().getLong(0)
                    : Integer.toUnsignedLong(getPointer().getInt(0)));
        }
        public void setValue(long value) {
            if (Native.SIZE_T_SIZE == 8) getPointer().setLong(0, value); else getPointer().setInt(0, (int) value);
        }
    }

    public static final class NativeHandle implements AutoCloseable {
        private final HANDLE handle;
        private final AtomicBoolean closed = new AtomicBoolean();
        public NativeHandle(HANDLE handle) { this.handle = handle; }
        public HANDLE get() { return handle; }
        public boolean valid() { return handle != null && handle.getPointer() != null
                && !WinBase.INVALID_HANDLE_VALUE.equals(handle); }
        @Override public void close() {
            if (valid() && closed.compareAndSet(false, true)) kernel32().CloseHandle(handle);
        }
    }

    public static Memory pointerArray(HANDLE... handles) {
        Memory memory = new Memory((long) Native.POINTER_SIZE * handles.length);
        for (int i = 0; i < handles.length; i++) memory.setPointer((long) i * Native.POINTER_SIZE, handles[i].getPointer());
        return memory;
    }
}
