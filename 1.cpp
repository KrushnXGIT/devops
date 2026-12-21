#include<iostream>
using namespace std;


void solve(){
    int n;
    cin>>n;
    //n is between 0..3
    if(n<=3){
        cout<<"-1"<<endl;
        return;
    }
    // n is even
    else if (n%2==0){
        for(int i=n;i>=1;i--){
            cout<<i<<" ";
        }
    }
    // n is odd
    else if (n%2!=0){
        for(int i=n;i>=1;i--){
            if(i==n){
                cout<<n-1<<" ";
                continue;
            }
            if(i==1){
                cout<<2<<" ";
                continue;
            }
            if(i==n-1){
                cout<<n<<" ";
                continue;
            }
            if(i==2){
                cout<<1<<" ";
                continue;
            }
            cout<<i<<" ";
        }
    }
    cout<<endl;
}
int main(){
    int t;
    cin>>t;
    while(t--){
    solve();
    }
    return 0;
}
