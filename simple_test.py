"""
Simple offline test script for Face Match API

Run this script while the server is running:
    python simple_test.py

Prerequisites:
- Server running on http://127.0.0.1:8000
- Two test images in test_images/ folder
"""

import httpx
import sys
from pathlib import Path


def test_health():
    """Test the health endpoint."""
    print("\n" + "="*60)
    print("🔍 Testing Health Endpoint")
    print("="*60)
    
    try:
        response = httpx.get("http://127.0.0.1:8000/api/v1/health", timeout=5.0)
        if response.status_code == 200:
            data = response.json()
            print(f"✅ Status: {response.status_code}")
            print(f"✅ Response: {data}")
            return True
        else:
            print(f"❌ Status: {response.status_code}")
            print(f"❌ Response: {response.text}")
            return False
    except Exception as e:
        print(f"❌ Error: {e}")
        return False


def test_version():
    """Test the version endpoint."""
    print("\n" + "="*60)
    print("🔍 Testing Version Endpoint")
    print("="*60)
    
    try:
        response = httpx.get("http://127.0.0.1:8000/api/v1/version", timeout=5.0)
        if response.status_code == 200:
            data = response.json()
            print(f"✅ Status: {response.status_code}")
            print(f"   Version: {data['version']}")
            print(f"   Model: {data['model']}")
            print(f"   Device: {data['device']}")
            print(f"   Threshold: {data['threshold']}")
            print(f"   Allow Multiple Faces: {data['allow_multiple_faces']}")
            return True
        else:
            print(f"❌ Status: {response.status_code}")
            print(f"❌ Response: {response.text}")
            return False
    except Exception as e:
        print(f"❌ Error: {e}")
        return False


def test_compare(image1_path, image2_path):
    """Test the compare endpoint with two images."""
    print("\n" + "="*60)
    print("🔍 Testing Compare Endpoint")
    print("="*60)
    print(f"   Image 1: {image1_path}")
    print(f"   Image 2: {image2_path}")
    
    try:
        # Check if files exist
        if not Path(image1_path).exists():
            print(f"❌ Image 1 not found: {image1_path}")
            return False
        
        if not Path(image2_path).exists():
            print(f"❌ Image 2 not found: {image2_path}")
            return False
        
        # Prepare files
        with open(image1_path, 'rb') as f1, open(image2_path, 'rb') as f2:
            files = {
                'image1': (Path(image1_path).name, f1, 'image/jpeg'),
                'image2': (Path(image2_path).name, f2, 'image/jpeg'),
            }
            
            print("   Sending request...")
            response = httpx.post(
                "http://127.0.0.1:8000/api/v1/compare",
                files=files,
                timeout=30.0
            )
        
        print(f"   Status: {response.status_code}")
        
        if response.status_code == 200:
            data = response.json()
            print(f"✅ Match: {data['match']}")
            print(f"✅ Similarity: {data['similarity']:.2f}%")
            print(f"✅ Latency: {data['latency_ms']:.1f}ms")
            
            # Interpretation
            if data['match']:
                print(f"   → Faces MATCH (similarity ≥ 45%)")
            else:
                print(f"   → Faces DO NOT match (similarity < 45%)")
            
            return True
        elif response.status_code == 422:
            error = response.json()
            print(f"⚠️  Validation Error: {error.get('detail', 'Unknown error')}")
            print("   Common causes:")
            print("   - No face detected in image")
            print("   - Multiple faces detected (set ALLOW_MULTIPLE_FACES=true)")
            print("   - Face too small or unclear")
            return False
        else:
            print(f"❌ Status: {response.status_code}")
            print(f"❌ Response: {response.text}")
            return False
            
    except Exception as e:
        print(f"❌ Error: {e}")
        return False


def main():
    """Run all tests."""
    print("\n" + "="*60)
    print("🚀 Face Match API - Offline Test Script")
    print("="*60)
    print("Server: http://127.0.0.1:8000")
    
    # Check if server is running
    try:
        httpx.get("http://127.0.0.1:8000/api/v1/health", timeout=2.0)
    except Exception:
        print("\n❌ ERROR: Server is not running!")
        print("\nStart the server first:")
        print("    uvicorn app.main:app --host 127.0.0.1 --port 8000")
        sys.exit(1)
    
    results = []
    
    # Test 1: Health
    results.append(("Health", test_health()))
    
    # Test 2: Version
    results.append(("Version", test_version()))
    
    # Test 3: Compare (if test images exist)
    test_images_dir = Path("test_images")
    
    # Look for any two image files
    image_files = []
    if test_images_dir.exists():
        for ext in ['*.jpg', '*.jpeg', '*.png', '*.JPG', '*.JPEG', '*.PNG']:
            image_files.extend(list(test_images_dir.glob(ext)))
    
    if len(image_files) >= 2:
        results.append(("Compare", test_compare(image_files[0], image_files[1])))
    else:
        print("\n" + "="*60)
        print("⚠️  Skipping Compare Test")
        print("="*60)
        print(f"   No test images found in: {test_images_dir.absolute()}")
        print("\n   To test the /compare endpoint:")
        print("   1. Create a 'test_images' folder")
        print("   2. Add two or more face photos (JPEG/PNG)")
        print("   3. Run this script again")
        print("\n   Or use Swagger UI: http://127.0.0.1:8000/docs")
    
    # Summary
    print("\n" + "="*60)
    print("📊 Test Results Summary")
    print("="*60)
    
    for name, passed in results:
        status = "✅ PASS" if passed else "❌ FAIL"
        print(f"{status} - {name}")
    
    all_passed = all(r[1] for r in results)
    
    print("\n" + "="*60)
    if all_passed:
        print("✅ All tests passed! API is working offline.")
    else:
        print("⚠️  Some tests failed. Check error messages above.")
    print("="*60)
    
    # Additional info
    print("\n💡 Next Steps:")
    print("   - Open browser: http://127.0.0.1:8000/docs")
    print("   - Upload your own face photos for testing")
    print("   - Check server logs for request details")
    print("   - See OFFLINE_TESTING_GUIDE.md for more examples")


if __name__ == "__main__":
    main()
