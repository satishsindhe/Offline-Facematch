"""Quick API test script - demonstrates offline functionality."""
import io
import httpx
from PIL import Image, ImageDraw


def create_test_face_image(size=(200, 200), face_size=80):
    """Create a simple test image with a face-like shape."""
    img = Image.new('RGB', size, color='white')
    draw = ImageDraw.Draw(img)
    
    # Draw face outline (circle)
    center_x, center_y = size[0] // 2, size[1] // 2
    left = center_x - face_size // 2
    top = center_y - face_size // 2
    right = center_x + face_size // 2
    bottom = center_y + face_size // 2
    
    # Face
    draw.ellipse([left, top, right, bottom], fill='#FFD8B4', outline='black', width=2)
    
    # Eyes
    eye_y = center_y - 10
    draw.ellipse([center_x - 25, eye_y - 5, center_x - 15, eye_y + 5], fill='black')
    draw.ellipse([center_x + 15, eye_y - 5, center_x + 25, eye_y + 5], fill='black')
    
    # Mouth
    mouth_y = center_y + 20
    draw.arc([center_x - 20, mouth_y - 10, center_x + 20, mouth_y + 10], 
             start=0, end=180, fill='black', width=2)
    
    return img


def image_to_bytes(image):
    """Convert PIL Image to JPEG bytes."""
    buf = io.BytesIO()
    image.save(buf, format='JPEG', quality=95)
    buf.seek(0)
    return buf.getvalue()


def test_health():
    """Test /health endpoint."""
    print("\n🔍 Testing /health endpoint...")
    response = httpx.get("http://127.0.0.1:8000/api/v1/health")
    print(f"Status: {response.status_code}")
    print(f"Response: {response.json()}")
    return response.status_code == 200


def test_version():
    """Test /version endpoint."""
    print("\n🔍 Testing /version endpoint...")
    response = httpx.get("http://127.0.0.1:8000/api/v1/version")
    print(f"Status: {response.status_code}")
    data = response.json()
    print(f"Response: {data}")
    print(f"  - Version: {data['version']}")
    print(f"  - Model: {data['model']}")
    print(f"  - Device: {data['device']}")
    print(f"  - Threshold: {data['threshold']}")
    return response.status_code == 200


def test_compare():
    """Test /compare endpoint with generated images."""
    print("\n🔍 Testing /compare endpoint...")
    print("Creating test face images...")
    
    # Create two test images
    image1 = create_test_face_image()
    image2 = create_test_face_image()
    
    image1_bytes = image_to_bytes(image1)
    image2_bytes = image_to_bytes(image2)
    
    print(f"Image 1 size: {len(image1_bytes)} bytes")
    print(f"Image 2 size: {len(image2_bytes)} bytes")
    
    # Send request
    files = {
        'image1': ('face1.jpg', image1_bytes, 'image/jpeg'),
        'image2': ('face2.jpg', image2_bytes, 'image/jpeg'),
    }
    
    print("Sending POST request...")
    response = httpx.post(
        "http://127.0.0.1:8000/api/v1/compare",
        files=files,
        timeout=30.0
    )
    
    print(f"Status: {response.status_code}")
    
    if response.status_code == 200:
        data = response.json()
        print(f"Response: {data}")
        print(f"  - Match: {data['match']}")
        print(f"  - Similarity: {data['similarity']:.2f}%")
        print(f"  - Latency: {data['latency_ms']:.1f}ms")
        return True
    else:
        print(f"Error: {response.text}")
        return False


def main():
    """Run all tests."""
    print("=" * 60)
    print("🚀 Face Match API - Offline Test Suite")
    print("=" * 60)
    
    results = []
    
    # Test health
    results.append(("Health", test_health()))
    
    # Test version
    results.append(("Version", test_version()))
    
    # Test compare
    results.append(("Compare", test_compare()))
    
    # Summary
    print("\n" + "=" * 60)
    print("📊 Test Results Summary")
    print("=" * 60)
    for name, passed in results:
        status = "✅ PASS" if passed else "❌ FAIL"
        print(f"{status} - {name}")
    
    all_passed = all(r[1] for r in results)
    print("\n" + ("✅ All tests passed!" if all_passed else "❌ Some tests failed"))
    print("\n💡 Note: Simple drawings may not be detected as faces.")
    print("   For real testing, use actual photos with faces.")
    print("=" * 60)


if __name__ == "__main__":
    main()
